package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 合成成员（lambda 体 / bridge）**必须进索引**，而且要带着 {@code ACC_SYNTHETIC} 标记。
 *
 * <p>为什么（2026-12-05 主导者裁定）：模组用 {@code @Inject}/{@code @Redirect} 打 lambda 体是常见手法。
 * 索引里没有它们，等于这一类注入在我们的视野里根本不存在，而症状会写成「模组请求的成员不存在」——
 * 把我们的债记到模组头上。
 *
 * <p>两条判据：**在场**（成员表里查得到）与**可分辨**（access 位带着 SYNTHETIC，消费方能分清
 * 真方法与编译器生成的体；不标记会让「按名字+描述符定位」多出一批同描述符候选而没人知道为什么）。
 */
class SyntheticMemberIndexTest {

    private static final String CLASS = "net/minecraft/class_310";
    private static final String LAMBDA = "lambda$new$5()V";
    private static final String BRIDGE = "get()Ljava/lang/Object;";

    @Test
    void lambdaBodiesAndBridgesReachTheIndexWithTheirSyntheticFlag(@TempDir Path directory) throws IOException {
        Path indexJar = indexJar(directory);
        HostClassIndex index = HostClassIndex.ofJar(indexJar);
        HostClassIndex.ClassFacts facts = index.facts(CLASS).orElseThrow();

        assertTrue(facts.methods().contains(LAMBDA), "lambda 体必须进索引: " + facts.methods());
        assertTrue(facts.methods().contains(BRIDGE), "bridge 也必须进索引: " + facts.methods());
        assertEquals(
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC,
                facts.methodAccess().get(LAMBDA).intValue(),
                "lambda 体的 access 要原样带过来（PRIVATE|SYNTHETIC），否则消费方分不清真方法");
        assertEquals(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC,
                facts.methodAccess().get(BRIDGE).intValue(),
                "bridge 的 access 同理");
        assertEquals(
                Opcodes.ACC_PUBLIC,
                facts.methodAccess().get("tick()V").intValue(),
                "普通方法的 access 不许被「标记合成」这件事顺手改掉");
    }

    @Test
    void theArtifactCountsItsSyntheticMembers(@TempDir Path directory) throws IOException {
        Path indexJar = indexJar(directory);
        String recorded = HostIndexJarBuilder.verifyProvenance(indexJar).get("source.synthetic.members");
        assertEquals(
                "2",
                recorded,
                "产物要自证「带出了几个合成成员」：被静默滤掉时索引看起来仍然完好，这一格是唯一凭据");
    }

    // ---------------------------------------------------------------- fixtures

    private static Path indexJar(Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "a", null, "java/lang/Object", null);
        method(writer, Opcodes.ACC_PUBLIC, "tick", "()V");
        method(writer, Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC, "lambda$new$5", "()V");
        method(writer, Opcodes.ACC_PUBLIC | Opcodes.ACC_BRIDGE | Opcodes.ACC_SYNTHETIC, "get", "()Ljava/lang/Object;");
        writer.visitEnd();
        Path classFile = classes.resolve("a.class");
        Files.createDirectories(classFile.getParent());
        Files.write(classFile, writer.toByteArray());

        Path client = jar(directory.resolve("client.jar"), classes);
        Path tiny = directory.resolve("map.tiny");
        Files.writeString(
                tiny,
                String.join("\n", "tiny\t2\t0\tofficial\tintermediary", "c\ta\tnet/minecraft/class_310", ""),
                StandardCharsets.UTF_8);
        return HostIndexJarBuilder.project(
                        client,
                        directory.resolve("index.jar"),
                        HostNameMappings.fromTinyV2("intermediary", tiny),
                        List.of(),
                        null,
                        null,
                        null,
                        null,
                        null)
                .jar();
    }

    private static void method(ClassWriter writer, int access, String name, String descriptor) {
        MethodVisitor visitor = writer.visitMethod(access, name, descriptor, null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        visitor.visitEnd();
    }

    private static Path jar(Path jarFile, Path classesRoot) throws IOException {
        try (OutputStream out = Files.newOutputStream(jarFile);
                JarOutputStream jar = new JarOutputStream(out);
                Stream<Path> files = Files.walk(classesRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                jar.putNextEntry(new JarEntry(
                        classesRoot.relativize(file).toString().replace(java.io.File.separatorChar, '/')));
                jar.write(Files.readAllBytes(file));
                jar.closeEntry();
            }
        }
        return jarFile;
    }
}
