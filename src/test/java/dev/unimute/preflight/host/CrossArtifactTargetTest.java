package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 目标落在<b>另一个制品</b>的类上（oculus 打 fabric-api 的 {@code indigo} 渲染类）。
 *
 * <p>那些字节就在本批加载的 jar 里，只查宿主索引会把它们记成「我们视野不完整」——一条指向我们自己的假债。
 * 而<b>没拿到制品表</b>时答案必须是 {@code UNKNOWN}，不许折成 {@code ABSENT}：
 * 「我们没问」与「这批里没有」是两个结论，折起来正是这条判据要防的事。
 */
final class CrossArtifactTargetTest {

    private static final String INDIGO =
            "net/fabricmc/fabric/impl/client/indigo/renderer/render/AbstractTerrainRenderContext";
    private static final String MEMBER = "render(Ljava/lang/Object;)V";

    @Test
    void withoutArtifactTableTheAnswerIsUnknownNotAbsent(@TempDir Path directory) throws IOException {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of("net/minecraft/class_310", false));
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar);

        assertEquals(HostClassBoundary.Origin.UNKNOWN, registry.targetOrigin(INDIGO.replace('/', '.')));
    }

    @Test
    void targetInsideAnotherArtifactResolvesInsteadOfBecomingOurGap(@TempDir Path directory) throws IOException {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of("net/minecraft/class_310", false));
        Path artifactJar = jar(directory.resolve("fabric-api.jar"), Map.of(INDIGO, true));

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar)
                .withArtifactClasses(HostClassIndex.ofJar(artifactJar));

        String dotted = INDIGO.replace('/', '.');
        assertEquals(HostClassBoundary.Origin.ARTIFACT, registry.targetOrigin(dotted));
        InjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Resolved.class, registry.resolve(dotted, MEMBER));
        assertEquals(dotted, resolved.declaredBy(), "声明者就是那个制品的类，不是宿主");
    }

    @Test
    void hostClassesStillAnswerHost(@TempDir Path directory) throws IOException {
        Path hostJar = jar(directory.resolve("host.jar"), Map.of("net/minecraft/class_310", false));
        Path artifactJar = jar(directory.resolve("fabric-api.jar"), Map.of(INDIGO, true));

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar)
                .withArtifactClasses(HostClassIndex.ofJar(artifactJar));

        assertEquals(HostClassBoundary.Origin.HOST, registry.targetOrigin("net.minecraft.class_310"));
    }

    private static Path jar(Path jar, Map<String, Boolean> classes) throws IOException {
        Files.createDirectories(jar.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, Boolean> entry : classes.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey() + ".class"));
                zip.write(classBytes(entry.getKey(), entry.getValue()));
                zip.closeEntry();
            }
        }
        return jar;
    }

    private static byte[] classBytes(String internalName, boolean withMember) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        if (withMember) {
            MethodVisitor method =
                    writer.visitMethod(Opcodes.ACC_PUBLIC, "render", "(Ljava/lang/Object;)V", null, null);
            method.visitCode();
            method.visitInsn(Opcodes.RETURN);
            method.visitMaxs(0, 2);
            method.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
