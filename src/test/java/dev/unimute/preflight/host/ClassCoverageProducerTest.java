package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 覆盖度的产出点：三档各由建源决定，且「0 个库」与「没取到库数」是两个值。
 *
 * <p>为什么这两条必须分开：COMPLETE 是我们愿意把「本版本确实没有这个类」说出口的唯一依据；
 * 它配不上正面证据时，那句归因就只是常量。而 libs=0 与 libs=- 共用一个 0 时，
 * 报表上再也看不出「我们根本没取到这个数」。
 */
class ClassCoverageProducerTest {

    private static final String HOST = "net.minecraft.client.MinecraftClient";

    @Test
    void hostJarIndexSaysIncompleteWithZeroLibraries(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(directory));

        assertEquals(
                dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage.INCOMPLETE,
                registry.classCoverage(HOST));
        assertEquals(0, registry.libraryJarCountExact().getAsInt(), "取到了、就是零个库");
        assertEquals(JarInjectionTargetRegistry.BuildSource.HOST_JAR, registry.indexProvenance().source());
        assertEquals(
                JarInjectionTargetRegistry.ProvenanceState.ABSENT,
                registry.indexProvenance().provenance(),
                "没有 provenance 清单的 jar 是 none，不是 mismatch");
    }

    @Test
    void callerSuppliedIndexSaysUnknownAndLibraryCountIsNotZero(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry =
                JarInjectionTargetRegistry.withIndex(HostClassIndex.ofJar(hostJar(directory)), null);

        assertEquals(
                dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage.UNKNOWN,
                registry.classCoverage(HOST));
        assertFalse(registry.libraryJarCountExact().isPresent(), "没取到库数就是空，不是 0");
        assertEquals(JarInjectionTargetRegistry.BuildSource.CALLER_INDEX, registry.indexProvenance().source());

        String evidence = registry.attributionEvidence(HOST);
        assertTrue(evidence.contains("coverage=UNKNOWN"), evidence);
        assertTrue(evidence.contains("libs=-"), "未知不许印成 0: " + evidence);
    }

    private static Path hostJar(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST.replace('.', '/') + ".class", hostClassBytes());
        Files.createDirectories(directory);
        Path jar = directory.resolve("host.jar");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }

    private static byte[] hostClassBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V21,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                HOST.replace('.', '/'),
                null,
                "java/lang/Object",
                null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
