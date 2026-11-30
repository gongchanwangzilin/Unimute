package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 覆盖度是结论，不是标签：{@code COMPLETE} 要能说清「我们问过哪三处」。
 *
 * <p>宿主索引再完整，也不回答「这个类会不会在本次加载的某个制品里」。不问制品表就声称完整，
 * 后面那句「本版本确实没有这个类」就没有依据——而那正是把责任推给模组的那句话。
 */
final class CoverageRequiresArtifactTableTest {

    @Test
    void withoutAskingTheArtifactsTheCoverageCannotBeComplete(@TempDir Path directory) throws IOException {
        Path clientJar = jar(directory, "client.jar", "epq");
        Path library = jar(directory, "netty.jar", "io/netty/channel/SimpleChannelInboundHandler");
        Path libraryList = Files.writeString(
                directory.resolve("libraries.txt"), library + "\n", StandardCharsets.UTF_8);

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientJarWithLibraries(
                clientJar, mojmap(directory), tiny(directory), tsrg(directory), libraryList);

        assertEquals(
                ClassCoverage.INCOMPLETE,
                registry.classCoverage("net/minecraft/world/entity/Entity"),
                "没问过制品表就不许声称「本版本没有这个类」");
        assertTrue(
                registry.indexProvenance().line().contains("provenance=present"),
                "建源指纹要在：它是 COMPLETE 的依据 → " + registry.indexProvenance().line());
        assertTrue(
                registry.indexProvenance().line().contains("digest=sha256:"),
                "指纹要能指着说清 → " + registry.indexProvenance().line());
    }

    @Test
    void askingTheArtifactsIsWhatMakesItComplete(@TempDir Path directory) throws IOException {
        Path clientJar = jar(directory, "client.jar", "epq");
        Path library = jar(directory, "netty.jar", "io/netty/channel/SimpleChannelInboundHandler");
        Path libraryList = Files.writeString(
                directory.resolve("libraries.txt"), library + "\n", StandardCharsets.UTF_8);
        Path artifact = jar(directory, "fabric-api.jar", "net/fabricmc/api/EnvType");

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientJarWithLibraries(
                        clientJar, mojmap(directory), tiny(directory), tsrg(directory), libraryList)
                .withArtifactClasses(HostClassIndex.ofJar(artifact));

        assertEquals(
                ClassCoverage.COMPLETE,
                registry.classCoverage("net/minecraft/world/entity/Entity"),
                "三处都问过（宿主索引 + 制品表 + 平台事实），「没有」才是结论");
        assertEquals(
                HostClassBoundary.Origin.ARTIFACT,
                registry.targetOrigin("net.fabricmc.api.EnvType"),
                "同一份制品表也要用来回答「这个目标归谁」");
    }

    private static Path mojmap(Path directory) throws IOException {
        return Files.writeString(
                directory.resolve("client-mappings.txt"),
                "net.minecraft.world.entity.Entity -> epq:\n"
                        + "    1:1:void <init>() -> <init>\n"
                        + "    2:2:void tick() -> a\n",
                StandardCharsets.UTF_8);
    }

    private static Path tiny(Path directory) throws IOException {
        return Files.writeString(
                directory.resolve("mappings.tiny"),
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\tepq\tnet/minecraft/class_340",
                        "\tm\t()V\t<init>\t<init>",
                        "\tm\t()V\ta\tmethod_1811",
                        ""),
                StandardCharsets.UTF_8);
    }

    private static Path tsrg(Path directory) throws IOException {
        return Files.writeString(
                directory.resolve("srg_to_official.tsrg"),
                String.join("\n", "epq net/minecraft/world/entity/Entity", "\ta m_1811_", ""),
                StandardCharsets.UTF_8);
    }

    private static Path jar(Path directory, String name, String internalName) throws IOException {
        Path jar = directory.resolve(name);
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry(internalName + ".class"));
            zip.write(writer.toByteArray());
            zip.closeEntry();
        }
        return jar;
    }
}
