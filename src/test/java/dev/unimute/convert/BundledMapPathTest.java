package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * jar 内映射表这条路（{@code META-INF/unimute/maps/} + {@code META-INF/unimute-maps.properties}）的三个结局。
 *
 * <p>用例造一份与打包脚本同形态的 jar 交给 {@code bundledMapPath}——合成 jar 走的是与产品同一条路；
 * 只断「没抛异常」等于没验内容，所以资源在的那条要逐字比对字节，并要求抽出来的文件还能当 tiny v2 读。
 */
class BundledMapPathTest {

    private static final String MANIFEST = "META-INF/unimute-maps.properties";
    private static final String MAP_DIR = "META-INF/unimute/maps/";
    private static final String TABLE = "mojmap-srg-0123456789abcdef.tiny";
    private static final String TINY = "tiny\t2\t0\tmojmap\tsrg\nc\tnet/minecraft/Foo\ta\n\tb\tfield_1_\n";

    @Test
    void bundledTableIsExtractedByteForByteAndParsesAsTiny(@TempDir Path dir) throws IOException {
        Path jar = writeJar(dir, manifest(sha256(TINY)), TINY);
        try (URLClassLoader resources = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
            Optional<Path> extracted = SrgMapping.bundledMapPath(SrgMapping.Bundled.MOJMAP_SRG, resources);
            assertTrue(extracted.isPresent(), "清单里有这张表，抽不出来就是把发行物里的表当成不存在");
            assertEquals(TINY, Files.readString(extracted.get(), StandardCharsets.UTF_8),
                    "抽出来的字节必须与打包进 jar 的那一份逐字相同");
            assertEquals(List.of("mojmap", "srg"), SrgMapping.tinyNamespaces(extracted.get()).orElseThrow(),
                    "抽出来的文件必须还能当 tiny v2 读：只断「没报错」等于没验内容");
        }
    }

    @Test
    void digestMismatchFailsWithTheProjectionCode(@TempDir Path dir) throws IOException {
        Path jar = writeJar(dir, manifest("0".repeat(64)), TINY);
        try (URLClassLoader resources = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
            UncheckedIOException refused = assertThrows(UncheckedIOException.class,
                    () -> SrgMapping.bundledMapPath(SrgMapping.Bundled.MOJMAP_SRG, resources));
            assertTrue(refused.getMessage().contains("SRG_PROJECTION_UNAVAILABLE"),
                    "发行物里的表与清单 sha256 不符必须带码拒绝，实际消息是 " + refused.getMessage());
        }
    }

    @Test
    void manifestWithoutThisKindIsEmptyNotBroken(@TempDir Path dir) throws IOException {
        Path jar = writeJar(dir, manifest(sha256(TINY)), TINY);
        try (URLClassLoader resources = new URLClassLoader(new URL[] {jar.toUri().toURL()}, null)) {
            assertFalse(SrgMapping.bundledMapPath(SrgMapping.Bundled.SRG_INTERMEDIARY, resources).isPresent(),
                    "清单里没有这一类就是「没打包」，要让调用方继续走文件系统那条路");
        }
    }

    private static String manifest(String sha) {
        return "dir=" + MAP_DIR + "\ncount=1\ntotal.bytes=" + TINY.length() + "\nmap." + TABLE + "=" + sha + " "
                + TINY.length() + "\n";
    }

    private static Path writeJar(Path dir, String manifest, String table) throws IOException {
        Path jar = dir.resolve("unimute-loader.jar");
        try (OutputStream file = Files.newOutputStream(jar); JarOutputStream out = new JarOutputStream(file)) {
            out.putNextEntry(new JarEntry(MANIFEST));
            out.write(manifest.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new JarEntry(MAP_DIR + TABLE));
            out.write(table.getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    private static String sha256(String text) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException missing) {
            throw new IOException("JDK 没有 SHA-256：这是环境问题，不能当成表不存在", missing);
        }
        return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }
}
