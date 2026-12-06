package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 模组写 {@code Paths.get(<自己 jar 的 URI>)} 必须两次都成功——这要求我们把该 URI 的 zipfs 打开并**留着**。
 *
 * <p>真机 r27 的栈（touhou_little_maid 的 {@code GetJarResources#copyFolder}）：
 * {@code Paths.get} → {@code ZipFileSystemProvider#getPath} → {@code getFileSystem} →
 * {@code FileSystemNotFoundException: null}。上游 Forge 在模组发现阶段就把每个 mod jar 的 FileSystem 开着，
 * 模组正依赖这一点；我们不打开，模组第一行读包内资源就抛，而报错指向模组。
 *
 * <p>两条方向都测，缺一条这条判据就是单向的：
 * <ol>
 *   <li>打开着的时候，同一 URI 连续 {@code Paths.get} 两次都成功（证明我们没在读一次之后关掉）；</li>
 *   <li>最后一个持有者归还之后，同一个 {@code Paths.get} 真的抛 {@link FileSystemNotFoundException}
 *       （证明第一条不是因为「JDK 一直开着」而恰好通过）。</li>
 * </ol>
 */
class ModJarFileSystemsTest {

    @Test
    void sameUriIsResolvableTwiceWhileWeHoldItAndGoneAfterWeReleaseIt(@TempDir Path directory) throws IOException {
        Path jar = jarWithEntry(directory, "twice.jar", "assets/probe.txt", "probe");
        URI uri = ModJarFileSystems.jarUri(jar);
        // 模组写的是「jar:file:…!/条目」这个形态（真机里 GetJarResources 就是拿它去 Paths.get）；
        // Path.of(URI) 对 zipfs 要求 URI 带条目段，不带就被 provider 判成「没有 path info」。
        URI inside = URI.create(uri + "!/assets/probe.txt");

        ModJarFileSystems.acquire(jar);
        try {
            Path first = Paths.get(inside);
            Path second = Paths.get(inside);
            assertNotNull(first, "第一次 Paths.get 必须给出路径");
            assertNotNull(second, "第二次同样必须成功——关掉再读就是模组那边那个异常");
            assertEquals(first.toAbsolutePath().normalize(), second.toAbsolutePath().normalize(),
                    "同一个 URI 两次解析必须是同一条路径");
            assertTrue(Files.exists(second), "解析出来的路径必须真的存在：" + second);
        } finally {
            ModJarFileSystems.release(jar);
        }

        assertThrows(FileSystemNotFoundException.class, () -> Paths.get(inside),
                "归还之后文件系统真的关掉了——否则上面那条断言证明不了「我们留着它」这件事");
    }

    @Test
    void aSecondLoaderReusesTheOpenFileSystemAndOnlyTheLastOneClosesIt(@TempDir Path directory) throws IOException {
        Path jar = jarWithEntry(directory, "shared.jar", "mod.json", "{}");
        URI inside = URI.create(ModJarFileSystems.jarUri(jar) + "!/mod.json");
        int reusedBefore = ModJarFileSystems.reusedCount();

        ModJarFileSystems.acquire(jar);
        ModJarFileSystems.acquire(jar);
        try {
            assertEquals(reusedBefore + 1, ModJarFileSystems.reusedCount(),
                    "第二份持有者不许新建第二份文件系统——那会让同一个 URI 出现两个真相");
        } finally {
            ModJarFileSystems.release(jar);
        }

        assertTrue(Files.exists(Paths.get(inside)), "还剩一个持有者时，文件系统必须仍然开着");

        ModJarFileSystems.release(jar);
        assertThrows(FileSystemNotFoundException.class, () -> Paths.get(inside), "最后一个持有者归还后才关");
    }

    private static Path jarWithEntry(Path directory, String name, String entry, String content) throws IOException {
        Path jar = directory.resolve(name);
        try (OutputStream raw = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(raw)) {
            zip.putNextEntry(new ZipEntry(entry));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return jar;
    }
}
