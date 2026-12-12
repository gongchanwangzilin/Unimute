package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「转换器版本」的覆盖面判据：它按**包**扫描参与投影语义的类，所以
 *
 * <ul>
 *   <li>往扫描根里多放一个 class → 版本必须变（不能出现「改了类还命中旧值」）；</li>
 *   <li>同一个类的字节变了 → 版本必须变；</li>
 *   <li>同样的输入 → 版本相同（排序固定，与文件系统顺序无关）。</li>
 * </ul>
 */
class ProjectionSemanticVersionTest {

    @Test
    void aNewClassInEitherSemanticPackageChangesTheVersion(@TempDir Path root) throws IOException {
        Path host = Files.createDirectories(root.resolve("dev/unimute/host"));
        Path preflight = Files.createDirectories(root.resolve("dev/unimute/preflight/host"));
        Files.write(host.resolve("A.class"), new byte[]{1});
        Files.write(preflight.resolve("B.class"), new byte[]{2});

        String before = ModByteProjection.semanticFingerprint(root);

        Files.write(host.resolve("C.class"), new byte[]{3});
        assertNotEquals(before, ModByteProjection.semanticFingerprint(root), "host 包多一个类必须换版本");

        Files.write(preflight.resolve("D.class"), new byte[]{4});
        assertNotEquals(before, ModByteProjection.semanticFingerprint(root), "preflight/host 多一个类必须换版本");
    }

    @Test
    void changedClassBytesChangeTheVersion(@TempDir Path root) throws IOException {
        Path host = Files.createDirectories(root.resolve("dev/unimute/host"));
        Files.createDirectories(root.resolve("dev/unimute/preflight/host"));
        Files.write(host.resolve("A.class"), new byte[]{1, 2, 3});
        String before = ModByteProjection.semanticFingerprint(root);

        Files.write(host.resolve("A.class"), new byte[]{1, 2, 4});
        assertNotEquals(before, ModByteProjection.semanticFingerprint(root), "类字节变了必须换版本");
    }

    @Test
    void identicalTreesGiveIdenticalVersionsAndMissingPackagesDisableIt(@TempDir Path root) throws IOException {
        Path first = Files.createDirectories(root.resolve("one"));
        Files.createDirectories(first.resolve("dev/unimute/host"));
        Files.createDirectories(first.resolve("dev/unimute/preflight/host"));
        Files.write(first.resolve("dev/unimute/host/A.class"), new byte[]{9});
        Files.write(first.resolve("dev/unimute/preflight/host/B.class"), new byte[]{8});

        Path second = Files.createDirectories(root.resolve("two"));
        Files.createDirectories(second.resolve("dev/unimute/host"));
        Files.createDirectories(second.resolve("dev/unimute/preflight/host"));
        Files.write(second.resolve("dev/unimute/host/A.class"), new byte[]{9});
        Files.write(second.resolve("dev/unimute/preflight/host/B.class"), new byte[]{8});

        assertTrue(ModByteProjection.semanticFingerprint(first).matches("[0-9a-f]{64}"));
        assertEquals(
                ModByteProjection.semanticFingerprint(first),
                ModByteProjection.semanticFingerprint(second),
                "同样的类字节必须给同样的版本（与目录名、遍历顺序无关）");

        Path incomplete = Files.createDirectories(root.resolve("incomplete"));
        Files.createDirectories(incomplete.resolve("dev/unimute/host"));
        assertEquals(
                "",
                ModByteProjection.semanticFingerprint(incomplete),
                "语义包整包缺失时返回空串（缓存停用），不许拿半个类根算出「版本」");
    }
}
