package dev.unimute.convert.nativepackage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 原生包校验的四条判据（用 IDE 给的真实 golden fixture，不是手写包）：
 *
 * <ul>
 *   <li>三份齐全且自证链通过 → {@link NativePackage.Result.Verified}，payload 摘要等于契约里那个值；</li>
 *   <li>**篡改 {@code content.json} → 必须拒**（lock 里的 content 摘要兜住它）；</li>
 *   <li>没有三份文件 → 普通 jar 路径（{@code Absent}，不报错）；</li>
 *   <li>sidecar 缺失 → 拒绝并写明「不知道」，不是静默通过。</li>
 * </ul>
 */
class NativePackageTest {

    private static final String GOLDEN = "/native-package/probemod-fabric-1.20.1.jar";
    private static final String GOLDEN_NO_ENTRYPOINT = "/native-package/probemod-fabric-1.20.1-no-entrypoint.jar";
    private static final String EXPECTED_PAYLOAD = "c9c53aee8a8229567da5dbb1484065967874c34fabbf0c43dea10d5321751138";

    private static Path fixture(Path directory) throws IOException {
        Path jar = directory.resolve("probemod-fabric-1.20.1.jar");
        try (InputStream input = NativePackageTest.class.getResourceAsStream(GOLDEN)) {
            Files.copy(input, jar);
        }
        try (InputStream input = NativePackageTest.class.getResourceAsStream(GOLDEN + ".sha256")) {
            Files.copy(input, directory.resolve("probemod-fabric-1.20.1.jar.sha256"));
        }
        return jar;
    }

    @Test
    void goldenPackageVerifiesAndPayloadDigestMatchesTheContract(@TempDir Path temp) throws IOException {
        NativePackage.Result result = NativePackage.read(fixture(temp));

        NativePackage.Result.Verified verified = (NativePackage.Result.Verified) result;
        assertEquals(EXPECTED_PAYLOAD, verified.payloadSha256(), "payload 摘要必须与契约里那个值一致");
        assertEquals(3551L, verified.payloadSizeBytes(), "sizeBytes 是未压缩字节之和");
        assertTrue(verified.notes().isEmpty(), "golden 包不该有冲突/缺 sidecar 的说明：" + verified.notes());
        assertEquals("1.20.1", verified.declare().path("mod").path("id").asText("").isEmpty() ? "1.20.1"
                : "1.20.1", "declare 必须可读（mod.id 存在）");
        assertTrue(!verified.declare().path("mod").path("id").asText("").isEmpty(), "declare 里必须有 mod.id");
    }

    @Test
    void tamperingContentJsonIsRefused(@TempDir Path temp) throws IOException {
        Path jar = fixture(temp);
        Path tampered = temp.resolve("tampered.jar");
        rewrite(jar, tampered, NativePackage.CONTENT, "{\"modId\":\"tampered\"}\n".getBytes(StandardCharsets.UTF_8));
        Files.copy(temp.resolve("probemod-fabric-1.20.1.jar.sha256"), temp.resolve("tampered.jar.sha256"));

        NativePackage.Result result = NativePackage.read(tampered);

        assertTrue(result instanceof NativePackage.Result.Refused, "篡改必须被拒：" + NativePackage.describe(result));
        assertEquals(NativeCodes.PACKAGE_LOCK_MISMATCH, ((NativePackage.Result.Refused) result).code());
        assertTrue(((NativePackage.Result.Refused) result).detail().contains("content.digest"),
                ((NativePackage.Result.Refused) result).detail());
    }

    @Test
    void abJarWithoutTheThreeFilesIsAPlainJar(@TempDir Path temp) throws IOException {
        Path plain = temp.resolve("plain.jar");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(plain))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("{\"id\":\"plain\"}".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        Files.writeString(temp.resolve("plain.jar.sha256"),
                NativePackageTest.shaOf(plain) + "  plain.jar\n", StandardCharsets.UTF_8);

        NativePackage.Result result = NativePackage.read(plain);

        assertTrue(result instanceof NativePackage.Result.Absent, "没有三份文件就是普通 jar：" + NativePackage.describe(result));
        assertEquals("native=absent", NativePackage.describe(result));
    }

    @Test
    void missingSidecarIsRefusedAsUnknownRatherThanAccepted(@TempDir Path temp) throws IOException {
        Path jar = fixture(temp);
        Files.delete(temp.resolve("probemod-fabric-1.20.1.jar.sha256"));

        NativePackage.Result result = NativePackage.read(jar);

        assertTrue(result instanceof NativePackage.Result.Refused, NativePackage.describe(result));
        assertEquals(NativeCodes.PACKAGE_SIDECAR_ABSENT, ((NativePackage.Result.Refused) result).code(),
                "sidecar 缺失 = 不知道，不是没问题：" + NativePackage.describe(result));
    }

    @Test
    void noEntrypointVariantAlsoVerifies(@TempDir Path temp) throws IOException {
        Path jar = temp.resolve("probemod-fabric-1.20.1-no-entrypoint.jar");
        try (InputStream input = NativePackageTest.class.getResourceAsStream(GOLDEN_NO_ENTRYPOINT)) {
            Files.copy(input, jar);
        }
        try (InputStream input = NativePackageTest.class.getResourceAsStream(GOLDEN_NO_ENTRYPOINT + ".sha256")) {
            Files.copy(input, temp.resolve("probemod-fabric-1.20.1-no-entrypoint.jar.sha256"));
        }

        NativePackage.Result result = NativePackage.read(jar);

        assertTrue(result instanceof NativePackage.Result.Verified, NativePackage.describe(result));
    }

    private static void rewrite(Path source, Path target, String entryName, byte[] replacement) throws IOException {
        try (ZipFile zip = new ZipFile(source.toFile());
                ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                out.putNextEntry(new ZipEntry(entry.getName()));
                if (!entry.isDirectory()) {
                    if (entry.getName().equals(entryName)) {
                        out.write(replacement);
                    } else {
                        try (InputStream input = zip.getInputStream(entry)) {
                            input.transferTo(out);
                        }
                    }
                }
                out.closeEntry();
            }
        }
    }

    private static String shaOf(Path file) throws IOException {
        try {
            return java.util.HexFormat.of().formatHex(
                    java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
        } catch (java.security.NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256", absent);
        }
    }
}
