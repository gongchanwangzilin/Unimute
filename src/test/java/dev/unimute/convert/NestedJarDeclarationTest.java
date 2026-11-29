package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * {@code jars} 声明的结局必须按容器在制品里的实际形态给，而不是一律记「内容不可用」。
 *
 * <p>来由：{@code NestedModules.collect} 一直会真的展开带描述符的内层容器并单独转换，
 * 也会把随包库跳过并写一行 OBSERVATION；而转换器那侧对每一条 {@code jars} 声明无条件写
 * 「内层模组的声明不进入转换，这部分代码在运行时不可用」。同一件事两处自述相反，
 * 而债记在没人欠的账上：真正转换过的内层模组被报表说成不可用，缺口件也就永远归不了零。
 */
class NestedJarDeclarationTest {

    @Test
    void containerWithItsOwnDescriptorIsRecordedAsObservation(@TempDir Path directory) throws Exception {
        Path inner = ModJarBuilder.write(
                directory.resolve("inner"),
                "inner.jar",
                Map.of("fabric.mod.json", descriptor("inner-mod")));
        FabricConverter.Outcome.Converted converted = convert(jarWith(directory, List.of("META-INF/jars/inner.jar"),
                Map.of("META-INF/jars/inner.jar", Files.readAllBytes(inner))));

        assertTrue(converted.gaps().isEmpty(), () -> "内层模组会被单独转换，不是我们的债: " + converted.gaps());
        assertTrue(
                converted.observations().stream()
                        .anyMatch(item -> item.declaration().equals("nested-jar-expanded:META-INF/jars/inner.jar")),
                () -> "展开过的内层容器要留一条观测: " + converted.observations());
    }

    @Test
    void containerWithoutDescriptorIsRecordedAsLibrary(@TempDir Path directory) throws Exception {
        Path library = ModJarBuilder.write(
                directory.resolve("lib"), "lib.jar", Map.of("com/example/Lib.class", plain("com/example/Lib")));
        FabricConverter.Outcome.Converted converted = convert(jarWith(directory, List.of("META-INF/jars/lib.jar"),
                Map.of("META-INF/jars/lib.jar", Files.readAllBytes(library))));

        assertTrue(converted.gaps().isEmpty(), () -> "随包库没有模组声明可丢: " + converted.gaps());
        assertTrue(
                converted.observations().stream()
                        .anyMatch(item -> item.declaration().equals("nested-library:META-INF/jars/lib.jar")),
                () -> "跳过的库要留一条观测: " + converted.observations());
    }

    @Test
    void declaredButAbsentContainerIsAModDefect(@TempDir Path directory) throws Exception {
        FabricConverter.Outcome outcome = new FabricConverter()
                .convert(SourceJar.open(jarWith(directory, List.of("META-INF/jars/gone.jar"), Map.of())));

        FabricConverter.Outcome.Refused refused = assertInstanceOf(FabricConverter.Outcome.Refused.class, outcome);
        assertEquals("MOD_METADATA_MISSING", refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("META-INF/jars/gone.jar"), refused.refusal().detail());
    }

    // ---- 制品构造 ----

    private static FabricConverter.Outcome.Converted convert(Path jar) throws java.io.IOException {
        return assertInstanceOf(FabricConverter.Outcome.Converted.class,
                new FabricConverter().convert(SourceJar.open(jar)));
    }

    private static Path jarWith(Path directory, List<String> declaredJars, Map<String, byte[]> extra)
            throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>(extra);
        entries.put("fabric.mod.json", outerDescriptor(declaredJars));
        entries.put("com/example/Outer.class", plain("com/example/Outer"));
        return ModJarBuilder.write(Files.createDirectories(directory.resolve("mod")), "outer.jar", entries);
    }

    private static byte[] outerDescriptor(List<String> declaredJars) {
        String jars = declaredJars.stream()
                .map(path -> "\"" + path + "\"")
                .collect(java.util.stream.Collectors.joining(", "));
        return ("{\"schemaVersion\":1,\"id\":\"outer-mod\",\"version\":\"1.0.0\",\"jars\":[" + jars + "]}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] descriptor(String id) {
        return ("{\"schemaVersion\":1,\"id\":\"" + id + "\",\"version\":\"1.0.0\"}")
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] plain(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
