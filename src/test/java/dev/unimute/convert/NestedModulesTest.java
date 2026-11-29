package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 内嵌 jar 的数据面：内嵌模组要作为独立模组出现在清单里（自带 id / 版本 / 依赖 / 来源标记），
 * 只展开一层，超出一层带码拒绝。
 *
 * <p>来由：47 件真实语料里 33 件带内嵌 jar，create 6.0.8 的内嵌 flywheel / Ponder、fabric-api 的
 * 53 个模块都是别人的依赖提供者。只读外层，它们在依赖判定里不存在，于是「同组里却报缺依赖」。
 */
class NestedModulesTest {

    private static final String FABRIC_ITF = "net/fabricmc/api/ModInitializer";

    @Test
    void embeddedModuleAppearsAsItsOwnEntryWithOriginMarkers(@TempDir Path directory) throws Exception {
        Path inner = ModJarBuilder.write(
                directory.resolve("inner"),
                "inner.jar",
                Map.of(
                        "fabric.mod.json",
                        fabricJson("inner-mod", "1.0.0", "\"main\": [\"com.example.Inner\"]"),
                        "com/example/Inner.class",
                        implementing("com/example/Inner")));
        Path outer = modWithEmbedded(directory, fabricJson("outer-mod", "2.0.0", "\"main\": [\"com.example.Outer\"]"),
                "com/example/Outer.class", implementing("com/example/Outer"), "META-INF/jars/inner.jar", inner);

        NestedModules.Result.Collected collected = assertInstanceOf(
                NestedModules.Result.Collected.class, NestedModules.collect(outer));

        assertEquals(2, collected.entries().size(), () -> "外层 + 一个内嵌模组 = 2 条: " + collected.entries());
        NestedModules.Entry outerEntry = collected.entries().get(0);
        NestedModules.Entry innerEntry = collected.entries().get(1);
        assertEquals("outer-mod", outerEntry.modId());
        assertTrue(!outerEntry.nested(), "外层不是内嵌");
        assertEquals("outer.jar", outerEntry.origin().replace("artifact-", ""));

        assertEquals("inner-mod", innerEntry.modId());
        assertEquals("1.0.0", innerEntry.version());
        assertTrue(innerEntry.nested(), "内嵌模组必须标出来");
        assertTrue(innerEntry.origin().contains("META-INF/jars/inner.jar"), innerEntry.origin());
        assertTrue(innerEntry.descriptorText().contains("inner-mod"), "描述符原文要随清单项给出，装配层不必再读 jar");
        assertEquals(LoaderClaims.Format.FABRIC, innerEntry.format());
    }

    @Test
    void embeddedLibraryWithoutDescriptorIsRecordedAsSkipped(@TempDir Path directory) throws Exception {
        Path library = ModJarBuilder.write(
                directory.resolve("lib"), "lib.jar", Map.of("com/example/Lib.class", plain("com/example/Lib")));
        Path outer = modWithEmbedded(directory, fabricJson("solo-mod", "1.0.0", "\"main\": [\"com.example.Solo\"]"),
                "com/example/Solo.class", implementing("com/example/Solo"), "META-INF/jars/lib.jar", library);

        NestedModules.Result.Collected collected = assertInstanceOf(
                NestedModules.Result.Collected.class, NestedModules.collect(outer));

        assertEquals(1, collected.entries().size(), "随包库不是模组，不进清单");
        assertTrue(
                collected.notes().stream().anyMatch(note -> note.startsWith("NESTED_LIBRARY_SKIPPED")),
                () -> "跳过的库要留一行，不许静默: " + collected.notes());
    }

    /**
     * 二级嵌套记债、跳过这一层，外层照常装载。
     *
     * <p>这条断言方向翻转过一次：当初定的是「二级嵌套整件拒绝（{@code NESTED_JAR_UNSUPPORTED}）」，
     * 后来按「能力缺口是债、不是模组的缺陷」改成记债 + 跳过——拒绝会让外层本来能跑的模组一起消失，
     * 而玩家看到的是「加载器拒了我的模组」。所以这里断言的是 Collected + 一行缺口说明。
     */
    @Test
    void secondLevelNestingIsRecordedAsDebtAndSkipped(@TempDir Path directory) throws Exception {
        Path deeper = ModJarBuilder.write(
                directory.resolve("deep"),
                "deep.jar",
                Map.of(
                        "fabric.mod.json",
                        fabricJson("deep-mod", "1.0.0", "\"main\": [\"com.example.Deep\"]"),
                        "com/example/Deep.class",
                        implementing("com/example/Deep")));
        Path middle = ModJarBuilder.write(
                directory.resolve("mid"),
                "middle.jar",
                Map.of(
                        "fabric.mod.json",
                        fabricJson("middle-mod", "1.0.0", "\"main\": [\"com.example.Middle\"]"),
                        "com/example/Middle.class",
                        implementing("com/example.Middle"),
                        "META-INF/jars/deep.jar",
                        Files.readAllBytes(deeper)));
        Path outer = modWithEmbedded(directory, fabricJson("top-mod", "1.0.0", "\"main\": [\"com.example.Top\"]"),
                "com/example/Top.class", implementing("com/example/Top"), "META-INF/jars/middle.jar", middle);

        NestedModules.Result.Collected collected = assertInstanceOf(
                NestedModules.Result.Collected.class, NestedModules.collect(outer));

        assertTrue(
                collected.notes().stream().anyMatch(note -> note.startsWith("NESTED_JAR_UNSUPPORTED")
                        && note.contains("META-INF/jars/middle.jar")
                        && note.contains("META-INF/jars/deep.jar")),
                () -> "二级嵌套要留一行缺口说明（外层内嵌路径 + 更深那层路径），不许静默跳过: " + collected.notes());
        assertFalse(collected.entries().isEmpty(), () -> "外层与中间层仍要进清单，缺债不等于不装载: " + collected.notes());
    }

    // ---- 制品构造 ----

    private static Path modWithEmbedded(
            Path directory,
            byte[] descriptor,
            String className,
            byte[] classBytes,
            String embeddedPath,
            Path embedded) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", descriptor);
        entries.put(className, classBytes);
        entries.put(embeddedPath, Files.readAllBytes(embedded));
        Path target = Files.createDirectories(directory.resolve("mod"));
        return ModJarBuilder.write(target, "outer.jar", entries);
    }

    private static byte[] fabricJson(String id, String version, String entrypoints) {
        return """
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "%s",
                  "entrypoints": { %s }
                }
                """.formatted(id, version, entrypoints)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] implementing(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", new String[] {FABRIC_ITF});
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] plain(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
