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
 * 覆盖度三档由建源决定；那一行证据只有一个产出方。
 *
 * <p>本条断言的是「谁拼这一行」：证据行必须与 CoverageEvidence#describe() 逐字相同，
 * 本类不再自拼一份同义字符串——同一个事实两个产出方必定漂移，合并后谁的断言红都说不清。
 */
class ClassCoverageProducerTest {

    private static final String HOST = "net.minecraft.client.MinecraftClient";

    @Test
    void hostJarIndexSaysIncompleteAndItsSourceIsTheHostJar(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(hostJar(directory));

        assertEquals(
                dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage.INCOMPLETE,
                registry.classCoverage(HOST));
        assertEquals(JarInjectionTargetRegistry.BuildSource.HOST_JAR, registry.indexProvenance().source());
        assertEquals(
                JarInjectionTargetRegistry.ProvenanceState.ABSENT,
                registry.indexProvenance().provenance(),
                "没有 provenance 清单的 jar 是 none，不是 mismatch");

        String evidence = registry.attributionEvidence(HOST);
        assertEquals(registry.coverageEvidence(HOST).describe(), evidence, "证据行只能有一个产出方");
        assertTrue(evidence.contains("coverage=INCOMPLETE"), evidence);
        assertTrue(evidence.contains("source=host-jar"), evidence);
        assertTrue(evidence.contains("provenance=none"), evidence);
    }

    @Test
    void callerSuppliedIndexSaysUnknownAndStatesWhy(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry =
                JarInjectionTargetRegistry.withIndex(HostClassIndex.ofJar(hostJar(directory)), null);

        assertEquals(
                dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage.UNKNOWN,
                registry.classCoverage(HOST));
        assertEquals(JarInjectionTargetRegistry.BuildSource.CALLER_INDEX, registry.indexProvenance().source());

        String evidence = registry.attributionEvidence(HOST);
        assertEquals(registry.coverageEvidence(HOST).describe(), evidence, "证据行只能有一个产出方");
        assertTrue(evidence.contains("coverage=UNKNOWN"), evidence);
        assertTrue(
                evidence.contains("source=caller-index"),
                "「这个数不适用」靠建源说，不靠 libs 的哨兵说: " + evidence);
        assertFalse(evidence.contains("libs=-"), "哨兵不许出现在证据行里: " + evidence);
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
