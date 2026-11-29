package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 一个 jar 装多个模组时，**嵌套模块必须进 UMIR 与依赖校验的模组集合**。
 *
 * <p>实测事故：c2me 把 26 个模块放在 {@code META-INF/jars/} 里，产品路径只转外层，于是
 * 依赖校验看见「{@code c2me-base} 不存在」，整件被判 {@code MOD_DEFECT/DEPENDENCY_MISSING}。
 * 那不是模组的依赖缺失，是我们没转——玩家会去装一个根本不需要装的 jar，报表还把它记成
 * 模组的缺陷，性质错。
 *
 * <p>两条用例缺一不可：只验「嵌套模块满足自依赖」会让判据变成「永远不报缺失」；
 * 只验「真缺依赖仍被拒」则证明不了嵌套模块进了集合。
 */
class NestedModuleDependencyTest {

    private static final String BASE_ID = "probemod-base";
    private static final String OUTER_ID = "probemod";

    /** ① 同一 jar 内嵌的模块满足外层的依赖：不产 {@code DEPENDENCY_MISSING}，两个模组都进计划。 */
    @Test
    void nestedModuleSatisfiesTheOuterModsDependency(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = nestedJar(directory.resolve("mods"), BASE_ID);

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertTrue(planned.modIds().contains(OUTER_ID),
                "外层模组必须在计划里: " + planned.modIds());
        assertTrue(planned.modIds().contains(BASE_ID),
                "嵌套模块必须进计划——它就在同一个 jar 里，运行期真的会被定义: " + planned.modIds());
    }

    /** ② 真的缺依赖（jar 里没有、也没别的制品提供）仍然被拒，并且点名缺的是哪一个。 */
    @Test
    void genuinelyMissingDependencyIsStillRefusedAndNamed(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path mod = nestedJar(directory.resolve("mods"), "ghostmod");

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class,
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        LoadRefusal first = refused.refusals().get(0);
        assertEquals("DEPENDENCY_MISSING", first.code(),
                "缺一个真的不存在的依赖，必须按依赖缺失拒绝: " + first);
        assertEquals(FailureKind.MOD_DEFECT, first.kind(), "缺依赖是模组侧的问题: " + first);
        assertTrue(first.detail().contains("ghostmod"),
                "拒绝必须点名缺的是哪一个 mod id: " + first.detail());
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("net/minecraft/client/MinecraftClient.class",
                ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        return ModJarBuilder.write(directory, "host.jar", entries);
    }

    /**
     * 外层模组 + 一个嵌套模块。
     *
     * @param dependencyId 外层声明成必需依赖的那个 mod id（嵌套模块自己是 {@value #BASE_ID}）
     */
    private static Path nestedJar(Path directory, String dependencyId) throws IOException {
        Path jar = directory.resolve("probemod.jar");
        Files.createDirectories(directory);
        byte[] nested = baseModuleJar();
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write(("""
                    {
                      "schemaVersion": 1,
                      "id": "%s",
                      "version": "1.0.0",
                      "name": "Probe",
                      "entrypoints": {
                        "main": ["com.example.probe.ProbeMod"]
                      },
                      "depends": {
                        "minecraft": ">=1.20 <1.21",
                        "fabricloader": ">=0.15.0",
                        "%s": "*"
                      }
                    }
                    """.formatted(OUTER_ID, dependencyId)).getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("com/example/probe/ProbeMod.class"));
            out.write(modInitializerClass());
            out.closeEntry();
            out.putNextEntry(new ZipEntry("META-INF/jars/probemod-base-1.0.0.jar"));
            out.write(nested);
            out.closeEntry();
        }
        return jar;
    }

    /**
     * 外层入口点类：实现 {@code net.fabricmc.api.ModInitializer}。
     *
     * <p>制品必须「被自己的代码实质化」，否则来源格式判定会按「声明了但没有代码」拒绝
     * （那是 L2 的判据，这里不该绕着它走——夹具就该是一份正常的 Fabric 制品）。
     */
    private static byte[] modInitializerClass() {
        String internal = "com/example/probe/ProbeMod";
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(
                org.objectweb.asm.ClassWriter.COMPUTE_FRAMES | org.objectweb.asm.ClassWriter.COMPUTE_MAXS) {
            @Override
            protected String getCommonSuperClass(String type1, String type2) {
                return "java/lang/Object";
            }
        };
        writer.visit(org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_SUPER,
                internal, null, "java/lang/Object", new String[] {"net/fabricmc/api/ModInitializer"});
        org.objectweb.asm.MethodVisitor init =
                writer.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        init.visitCode();
        init.visitVarInsn(org.objectweb.asm.Opcodes.ALOAD, 0);
        init.visitMethodInsn(org.objectweb.asm.Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        init.visitInsn(org.objectweb.asm.Opcodes.RETURN);
        init.visitMaxs(0, 0);
        init.visitEnd();
        org.objectweb.asm.MethodVisitor body =
                writer.visitMethod(org.objectweb.asm.Opcodes.ACC_PUBLIC, "onInitialize", "()V", null, null);
        body.visitCode();
        body.visitInsn(org.objectweb.asm.Opcodes.RETURN);
        body.visitMaxs(0, 0);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个最小的类：夹具只要求「模块里有代码」，不要让测试依赖别的测试编译产物。 */
    private static byte[] probeClass() {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(
                org.objectweb.asm.ClassWriter.COMPUTE_FRAMES | org.objectweb.asm.ClassWriter.COMPUTE_MAXS);
        writer.visit(org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_SUPER,
                "com/example/base/ProbeBase", null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 嵌套模块本身：自己的 fabric.mod.json + 一个类，够转换器认出它是一个模组。 */
    private static byte[] baseModuleJar() throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(bytes)) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write(("""
                    {
                      "schemaVersion": 1,
                      "id": "%s",
                      "version": "1.0.0",
                      "name": "Probe Base"
                    }
                    """.formatted(BASE_ID)).getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry("com/example/base/ProbeBase.class"));
            out.write(probeClass());
            out.closeEntry();
        }
        return bytes.toByteArray();
    }
}
