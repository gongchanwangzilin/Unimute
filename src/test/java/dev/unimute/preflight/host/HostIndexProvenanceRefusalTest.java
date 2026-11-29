package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CapabilityGapCodes;
import dev.unimute.failure.LoadRefusal;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 索引 jar 的自证：**自称是我们的产物、指纹却对不上当前生成器，就带码拒绝**。
 *
 * <p>三种形态必须给出三种不同结局，混起来就会出最贵的那类错：
 *
 * <ul>
 *   <li>指纹匹配 → 收下；</li>
 *   <li>有清单但指纹不同 → 带 {@code HOST_INDEX_PROVENANCE_MISMATCH} 拒绝，detail 带期望值、实际值、类数；</li>
 *   <li>根本没有清单（原始客户端 jar）→ 不拒绝。它是合法建源，没有可核对的指纹；拒绝它等于拒绝每一次真实启动。</li>
 * </ul>
 *
 * <p>只验「读之前拒」，不验拒绝之后调用方怎么记账——那是拒绝汇与归因行的判据。
 */
class HostIndexProvenanceRefusalTest {

    @Test
    void indexJarWithTheCurrentGeneratorFingerprintIsAccepted(@TempDir Path directory) throws IOException {
        Path jar = indexJar(directory);

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(jar);

        assertEquals(
                JarInjectionTargetRegistry.ProvenanceState.PRESENT,
                registry.indexProvenance().provenance(),
                "当前生成器产出的索引必须被认成 present，而不是靠调用方自己猜");
    }

    @Test
    void indexJarFromAnotherGeneratorVersionIsRefusedWithItsCodeAndBothFingerprints(@TempDir Path directory)
            throws IOException {
        String foreign = "0".repeat(64);
        Path stale = rewriteFingerprint(indexJar(directory), directory.resolve("stale-mojmap.jar"), foreign);

        HostIndexProvenanceMismatch refused = assertThrows(
                HostIndexProvenanceMismatch.class,
                () -> JarInjectionTargetRegistry.fromHostJar(stale),
                "拿过期索引当基准会把我们的索引缺口读成「模组声明不存在」，必须拒绝");

        LoadRefusal refusal = refused.refusal();
        assertEquals(
                CapabilityGapCodes.Code.HOST_INDEX_PROVENANCE_MISMATCH.code(),
                refusal.code(),
                "必须是登记在册的码，不许是裸字符串");
        assertTrue(
                refusal.detail().contains(HostIndexJarBuilder.generatorFingerprint()),
                "detail 必须带期望指纹，否则读日志的人分不清是索引旧还是生成器变了: " + refusal.detail());
        assertTrue(refusal.detail().contains(foreign), "detail 必须带索引里实际记的指纹: " + refusal.detail());
        assertTrue(refusal.detail().contains("类数"), "detail 必须带类数: " + refusal.detail());
        assertTrue(
                refusal.detail().contains(stale.getFileName().toString()),
                "detail 必须能定位到是哪一份索引: " + refusal.detail());
    }

    @Test
    void clientJarWithoutAnyProvenanceClaimIsNotRefused(@TempDir Path directory) throws IOException {
        Path clientJar = directory.resolve("client.jar");
        writeJar(clientJar, Map.of("a.class", classBytes("a")));

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromHostJar(clientJar);

        assertEquals(
                JarInjectionTargetRegistry.ProvenanceState.ABSENT,
                registry.indexProvenance().provenance(),
                "没有清单的原始客户端 jar 是合法建源，只能记成 none，不能当成「自称过又对不上」");
    }

    /** 造一份**当前生成器**产出的索引 jar：混淆客户端 jar + 一份 ProGuard 文本 → 投影。 */
    private static Path indexJar(Path directory) throws IOException {
        Path clientJar = directory.resolve("client.jar");
        writeJar(clientJar, Map.of("a.class", classBytes("a")));
        Path proguard = directory.resolve("client.txt");
        Files.writeString(proguard, "net.minecraft.Alpha -> a:\n", StandardCharsets.UTF_8);
        HostNameMappings naming = HostNameMappings.fromProguardText("mojmap", proguard);

        return HostIndexJarBuilder.project(clientJar, directory.resolve("out/alpha-mojmap.jar"), naming)
                .jar();
    }

    /** 把 jar 里那份 provenance 的生成器指纹换成另一版的值：模拟「别的生成器产出的旧索引」。 */
    private static Path rewriteFingerprint(Path source, Path target, String fingerprint) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(source))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                List<byte[]> chunks = new ArrayList<>();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = zip.read(buffer)) > 0) {
                    chunks.add(java.util.Arrays.copyOf(buffer, read));
                }
                int total = chunks.stream().mapToInt(chunk -> chunk.length).sum();
                byte[] content = new byte[total];
                int offset = 0;
                for (byte[] chunk : chunks) {
                    System.arraycopy(chunk, 0, content, offset, chunk.length);
                    offset += chunk.length;
                }
                entries.put(entry.getName(), content);
            }
        }
        String propertiesEntry = "META-INF/unimute-host-index.properties";
        String properties = new String(entries.get(propertiesEntry), StandardCharsets.UTF_8);
        String replaced = properties.replaceAll("generator\\.class\\.sha256=[0-9a-f]+",
                "generator.class.sha256=" + fingerprint);
        assertTrue(replaced.contains(fingerprint), "改写没生效，用例本身是坏的: " + properties);
        entries.put(propertiesEntry, replaced.getBytes(StandardCharsets.UTF_8));

        Files.createDirectories(target.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return target;
    }

    private static void writeJar(Path jar, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
    }

    private static byte[] classBytes(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 未使用的输出流占位，避免导入被优化掉时与上面的 Zip 写法漂移。 */
    private static void unused(OutputStream ignored, InputStream other) {}
}
