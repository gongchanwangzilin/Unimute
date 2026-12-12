package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 测试夹具里的二进制（探针 jar 与它们的 {@code .sha256}）必须在冻结清单里，且**改一个字节就要被看见**。
 *
 * <p>为什么单独一条：这批文件曾经不在清单里。`native-package` 的用例拿 {@code .sha256} 钉住 jar，
 * 而两者都不受保护时，改掉 jar 里一个字节、把那行 sha 一起改掉，用例照样绿——「被看不见的改动放行」
 * 比「多登记几个文件」贵得多。{@link ContractFreezer#isFreezable} 因此收下 {@code .jar} 与 {@code .sha256}
 * 两种扩展名，且只收这两种（任意二进制一律不进清单）。
 */
class FixtureBinaryIsFrozenTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path FIXTURES = REPOSITORY_ROOT.resolve("src/test/resources");

    @Test
    void everyFixtureBinaryIsRegisteredWithItsExactBytes() throws IOException {
        List<String> problems = new ArrayList<>();
        Map<String, String> manifest = ContractFreezer.readManifest(REPOSITORY_ROOT);
        for (String relative : fixtureBinaries()) {
            String recorded = manifest.get(relative);
            if (recorded == null) {
                problems.add(relative + "（在夹具目录里，却不在冻结清单）");
                continue;
            }
            String actual = sha256Hex(Files.readAllBytes(REPOSITORY_ROOT.resolve(relative)));
            if (!recorded.equals(actual)) {
                problems.add(relative + "（清单登记 " + recorded + "，实际 " + actual + "）");
            }
        }
        assertEquals(List.of(), problems, "夹具二进制必须逐字节登记进冻结清单");
    }

    @Test
    void oneChangedByteInAFixtureJarChangesItsRecordedHash(@TempDir Path directory) throws IOException {
        Path jar = directory.resolve("src/test/resources/native-package/probe.jar");
        Path digest = directory.resolve("src/test/resources/native-package/probe.jar.sha256");
        Files.createDirectories(jar.getParent());
        byte[] original = "PK\u0003\u0004probe-fixture".getBytes(StandardCharsets.ISO_8859_1);
        Files.write(jar, original);
        Files.writeString(digest, sha256Hex(original) + "  probe.jar\n");

        Map<String, String> before = ContractFreezer.hashTree(directory);
        String jarKey = "src/test/resources/native-package/probe.jar";
        String digestKey = jarKey + ".sha256";
        assertNotNull(before.get(jarKey), "夹具 jar 必须进清单: " + before.keySet());
        assertNotNull(before.get(digestKey), "夹具的 .sha256 必须一起进清单: " + before.keySet());

        byte[] mutated = original.clone();
        mutated[mutated.length - 1] ^= 0x01;
        Files.write(jar, mutated);

        Map<String, String> after = ContractFreezer.hashTree(directory);
        assertNotEquals(
                before.get(jarKey),
                after.get(jarKey),
                "改一个字节后清单哈希必须变——不变就说明这类文件根本没被看住");
        assertNotEquals(
                before.get(jarKey), sha256Hex(mutated), "变的是登记值而不是被比对的字节");
    }

    @Test
    void oneChangedByteInAWrittenDigestIsAlsoVisible(@TempDir Path directory) throws IOException {
        Path digest = directory.resolve("src/test/resources/native-package/probe.jar.sha256");
        Files.createDirectories(digest.getParent());
        Files.writeString(digest, "0".repeat(64) + "  probe.jar\n");
        String key = "src/test/resources/native-package/probe.jar.sha256";
        Map<String, String> before = ContractFreezer.hashTree(directory);
        assertNotNull(before.get(key), "校验和文件本身也要在清单里: " + before.keySet());
        Files.writeString(digest, "1" + "0".repeat(63) + "  probe.jar\n");
        Map<String, String> after = ContractFreezer.hashTree(directory);
        assertNotEquals(before.get(key), after.get(key), ".sha256 改一个字符也必须被看见");
    }

    @Test
    void otherBinariesStayOutOfTheManifest(@TempDir Path directory) throws IOException {
        Path resources = directory.resolve("src/test/resources/native-package");
        Files.createDirectories(resources);
        Files.write(resources.resolve("screenshot.png"), new byte[] {1, 2, 3});
        Files.write(resources.resolve("Compiled.class"), new byte[] {(byte) 0xCA, (byte) 0xFE});
        Files.write(resources.resolve("archive.zip"), new byte[] {4, 5});
        Map<String, String> hashes = ContractFreezer.hashTree(directory);
        assertTrue(hashes.isEmpty(), "只收 .jar 与 .sha256 两种扩展名，其它二进制不许被顺手拉进清单: " + hashes.keySet());
        assertFalse(
                hashes.keySet().stream().anyMatch(each -> each.endsWith(".png") || each.endsWith(".class")),
                "任意二进制不进清单");
    }

    /** 夹具目录里所有 {@code .jar} 与 {@code .sha256}，仓库相对路径、固定排序。 */
    private static List<String> fixtureBinaries() throws IOException {
        if (!Files.isDirectory(FIXTURES)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(FIXTURES)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".jar") || path.toString().endsWith(".sha256"))
                    .map(path -> REPOSITORY_ROOT.relativize(path).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        }
    }

    private static String sha256Hex(byte[] content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            StringBuilder out = new StringBuilder();
            for (byte each : digest.digest(content)) {
                out.append(String.format("%02x", each));
            }
            return out.toString();
        } catch (NoSuchAlgorithmException noDigest) {
            throw new IllegalStateException("JVM 必须提供 SHA-256", noDigest);
        }
    }
}
