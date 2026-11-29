package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 不需要真实 Minecraft 的固定样本：映射文档解析 + 索引投影。
 *
 * <p>样本自己造一个「混淆客户端 jar」（类 {@code a} 继承 {@code b}，方法名全是 {@code a}/{@code b}），
 * 配一份 ProGuard 文本和一份 Tiny v2 文本，断言投影结果在目标命名空间里逐字符合预期。这样「重映射逻辑」在没有
 * 客户端的机器上也有执行证据，而不是只有本机能跑的真实语料测试。
 */
class HostIndexJarBuilderTest {

    private static final String OBF_ALPHA = "a";
    private static final String OBF_BETA = "b";
    private static final String OBF_GAMMA = "c";

    @Test
    void projectsObfuscatedClassesIntoTheRequestedNamespace(@TempDir Path directory) throws IOException {
        Path clientJar = clientJar(directory);
        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                """
                # 固定样本：三个类、两个方法
                net.minecraft.Alpha -> a:
                    1:1:void <init>() -> <init>
                    2:2:void run() -> a
                    3:3:net.minecraft.Gamma compute(int) -> b
                net.minecraft.Beta -> b:
                    1:1:void <init>() -> <init>
                net.minecraft.Gamma -> c:
                """,
                StandardCharsets.UTF_8);

        HostNameMappings naming = HostNameMappings.fromProguardText("mojmap", proguard);
        HostIndexJarBuilder.Projection projection =
                HostIndexJarBuilder.project(clientJar, directory.resolve("out/alpha-mojmap.jar"), naming);

        assertEquals("mojmap", projection.namespace());
        assertEquals(3, projection.sourceClasses());
        HostClassIndex index = HostClassIndex.ofJar(projection.jar());
        assertEquals(Set.of("net.minecraft.Alpha", "net.minecraft.Beta", "net.minecraft.Gamma"), index.classNames());
        HostClassIndex.ClassFacts alpha = index.facts("net.minecraft.Alpha").orElseThrow();
        assertEquals("net.minecraft.Beta", alpha.superClassName().orElseThrow());
        assertEquals(Set.of("<init>()V", "run()V", "compute(I)Lnet/minecraft/Gamma;"), alpha.methods());
        assertTrue(index.facts("net.minecraft.Gamma").orElseThrow().superClassName().isEmpty()
                        || "java.lang.Object".equals(
                                index.facts("net.minecraft.Gamma").orElseThrow().superClassName().orElseThrow()),
                "接口在字节码里没有父类，投影不得凭空给它编一个父类之外的事实");
    }

    @Test
    void projectsTheSameClassesIntoIntermediaryNames(@TempDir Path directory) throws IOException {
        Path clientJar = clientJar(directory);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\ta\tnet/minecraft/class_1",
                        "\tm\t()V\t<init>\t<init>",
                        "\tm\t()V\ta\tmethod_1",
                        "\tm\t(I)Lc;\tb\tmethod_2",
                        "c\tb\tnet/minecraft/class_2",
                        "\tm\t()V\t<init>\t<init>",
                        "c\tc\tnet/minecraft/class_3",
                        ""),
                StandardCharsets.UTF_8);

        HostNameMappings naming = HostNameMappings.fromTinyV2("intermediary", tiny);
        HostIndexJarBuilder.Projection projection =
                HostIndexJarBuilder.project(clientJar, directory.resolve("out/alpha-intermediary.jar"), naming);

        HostClassIndex index = HostClassIndex.ofJar(projection.jar());
        assertEquals(Set.of("net.minecraft.class_1", "net.minecraft.class_2", "net.minecraft.class_3"), index.classNames());
        HostClassIndex.ClassFacts alpha = index.facts("net/minecraft/class_1").orElseThrow();
        assertEquals("net.minecraft.class_2", alpha.superClassName().orElseThrow());
        assertEquals(Set.of("<init>()V", "method_1()V", "method_2(I)Lnet/minecraft/class_3;"), alpha.methods());
    }

    @Test
    void unmappedMembersKeepTheirSourceNameInsteadOfBeingGuessed(@TempDir Path directory) throws IOException {
        Path clientJar = clientJar(directory);
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny,
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\ta\tnet/minecraft/class_1",
                        "c\tb\tnet/minecraft/class_2",
                        "c\tc\tnet/minecraft/class_3",
                        ""),
                StandardCharsets.UTF_8);

        HostNameMappings naming = HostNameMappings.fromTinyV2("intermediary", tiny);
        HostIndexJarBuilder.Projection projection =
                HostIndexJarBuilder.project(clientJar, directory.resolve("out/classes-only.jar"), naming);

        HostClassIndex.ClassFacts alpha = HostClassIndex.ofJar(projection.jar())
                .facts("net/minecraft/class_1")
                .orElseThrow();
        assertEquals(
                Set.of("<init>()V", "a()V", "b(I)Lnet/minecraft/class_3;"),
                alpha.methods(),
                "成员名没有对照时保留原文，但描述符里的类型仍要按类表换成目标命名空间");
    }

    @Test
    void projectionIsByteForByteDeterministic(@TempDir Path directory) throws IOException {
        Path clientJar = clientJar(directory);
        Path proguard = directory.resolve("client.txt");
        Files.writeString(
                proguard,
                """
                net.minecraft.Alpha -> a:
                    1:1:void <init>() -> <init>
                    2:2:void run() -> a
                    3:3:net.minecraft.Gamma compute(int) -> b
                net.minecraft.Beta -> b:
                    1:1:void <init>() -> <init>
                net.minecraft.Gamma -> c:
                """,
                StandardCharsets.UTF_8);
        HostNameMappings naming = HostNameMappings.fromProguardText("mojmap", proguard);

        HostIndexJarBuilder.Projection first = HostIndexJarBuilder.project(clientJar, directory.resolve("one.jar"), naming);
        HostIndexJarBuilder.Projection second =
                HostIndexJarBuilder.project(clientJar, directory.resolve("two.jar"), naming);

        assertEquals(first.sha256(), second.sha256(), "同一份输入两次投影必须逐字节相同");
    }

    @Test
    void malformedMappingDocumentIsRejectedWithItsLineNumber(@TempDir Path directory) throws IOException {
        Path proguard = directory.resolve("broken.txt");
        Files.writeString(proguard, "net.minecraft.Alpha -> a:\n    这一行既不是类头也不是成员\n", StandardCharsets.UTF_8);

        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, () -> HostNameMappings.fromProguardText("mojmap", proguard));
        assertTrue(thrown.getMessage().contains("第 2 行"), thrown.getMessage());
    }

    @Test
    void tinyDocumentWithoutTheRequestedNamespaceIsRejected(@TempDir Path directory) throws IOException {
        Path tiny = directory.resolve("mappings.tiny");
        Files.writeString(
                tiny, "tiny\t2\t0\tofficial\tnamed\nc\ta\tnet/minecraft/Alpha\n", StandardCharsets.UTF_8);

        assertThrows(IllegalArgumentException.class, () -> HostNameMappings.fromTinyV2("intermediary", tiny));
    }

    @Test
    void jarWithoutAnyClassIsRejected(@TempDir Path directory) throws IOException {
        Path empty = directory.resolve("empty.jar");
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(empty))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("readme.txt"));
            zip.write("没有 class".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Path proguard = directory.resolve("client.txt");
        Files.writeString(proguard, "net.minecraft.Alpha -> a:\n", StandardCharsets.UTF_8);
        HostNameMappings naming = HostNameMappings.fromProguardText("mojmap", proguard);

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> HostIndexJarBuilder.project(empty, directory.resolve("out.jar"), naming));
        assertTrue(thrown.getMessage().contains("没有任何 class"), thrown.getMessage());
        assertFalse(Files.exists(directory.resolve("out.jar")), "失败时不得留下半份索引");
    }

    private static Path clientJar(Path directory) throws IOException {
        return ModJarWriter.write(
                directory,
                "client.jar",
                Map.of(
                        OBF_ALPHA,
                                classBytes(
                                        OBF_ALPHA,
                                        OBF_BETA,
                                        false,
                                        List.of("<init>()V", "a()V", "b(I)L" + OBF_GAMMA + ";")),
                        OBF_BETA, classBytes(OBF_BETA, "java/lang/Object", false, List.of("<init>()V")),
                        OBF_GAMMA, classBytes(OBF_GAMMA, "java/lang/Object", true, List.of())));
    }

    private static byte[] classBytes(
            String internalName, String superName, boolean isInterface, List<String> methods) {
        ClassWriter writer = new ClassWriter(0);
        int access = Opcodes.ACC_PUBLIC
                | (isInterface ? Opcodes.ACC_INTERFACE | Opcodes.ACC_ABSTRACT : Opcodes.ACC_SUPER);
        writer.visit(Opcodes.V21, access, internalName, null, superName, null);
        for (String method : methods) {
            int paren = method.indexOf('(');
            int methodAccess = isInterface ? Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT : Opcodes.ACC_PUBLIC;
            MethodVisitor visitor =
                    writer.visitMethod(methodAccess, method.substring(0, paren), method.substring(paren), null, null);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 极简 jar 写入：条目名就是类名 + {@code .class}。 */
    private static final class ModJarWriter {

        private ModJarWriter() {}

        static Path write(Path directory, String fileName, Map<String, byte[]> classes) throws IOException {
            Files.createDirectories(directory);
            Path jar = directory.resolve(fileName);
            try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) {
                for (Map.Entry<String, byte[]> entry : new java.util.TreeMap<>(classes).entrySet()) {
                    zip.putNextEntry(new java.util.zip.ZipEntry(entry.getKey() + ".class"));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            return jar;
        }
    }
}
