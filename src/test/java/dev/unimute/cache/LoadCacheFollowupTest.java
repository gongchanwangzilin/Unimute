package dev.unimute.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 加载缓存跟进的判据（新增文件，不动已冻结的 {@code LoadCacheTest}）：
 *
 * <ol>
 *   <li>根目录可覆盖（{@code -Dunimute.cache.dir}），覆盖后用户家目录下的生产缓存一个文件都不许被写；</li>
 *   <li>清理那一行把「删了几条 / 留了几条」与「删的是哪一类」并列，过期与坏记录**不合并成一个数**。</li>
 * </ol>
 */
class LoadCacheFollowupTest {

    /** 30 天的秒数：用例里只做算术，不 sleep。 */
    private static final int THIRTY_DAYS_SECONDS = 30 * 86_400;

    @TempDir
    Path temporary;

    private static final class Clock {
        private long now = 1_700_000_000L;

        long get() {
            return now;
        }

        void advance(long seconds) {
            now += seconds;
        }
    }

    @Test
    void rootOverrideMovesEveryWriteAwayFromTheProductionDirectory() throws IOException {
        Path override = temporary.resolve("override-root");
        String previous = System.getProperty(LoadCache.ROOT_PROPERTY);
        System.setProperty(LoadCache.ROOT_PROPERTY, override.toString());
        try {
            assertEquals(override, LoadCache.defaultRoot(), "覆盖键必须决定根目录");
            assertEquals(
                    Path.of(System.getProperty("user.home"), ".unimute", "cache", "loads"),
                    LoadCache.productionRoot(),
                    "生产根不随覆盖键变化");

            List<Path> productionBefore = entries(LoadCache.productionRoot());
            LoadCache cache = LoadCache.open();

            assertEquals(override, cache.root());
            assertTrue(cache.overriddenRoot(), "覆盖根必须被标记：装配点据此不自动清理");

            Path artifact = temporary.resolve("artifact.jar");
            Files.write(artifact, new byte[]{1, 2, 3});
            String sha = cache.artifactSha256(artifact).orElseThrow();
            cache.store(new CacheKey(sha, "converter/1", "mappings/1"), sha, "class:foo", new byte[]{9});

            assertEquals(1, entries(override).size(), "写入必须落在覆盖根里");
            assertEquals(productionBefore, entries(LoadCache.productionRoot()),
                    "覆盖根之外（用户家目录的生产缓存）一个文件都不许被写");
        } finally {
            if (previous == null) {
                System.clearProperty(LoadCache.ROOT_PROPERTY);
            } else {
                System.setProperty(LoadCache.ROOT_PROPERTY, previous);
            }
        }
    }

    @Test
    void sweepLineSeparatesExpiredFromCorrupt() throws IOException {
        Path root = temporary.resolve("cache");
        Clock clock = new Clock();
        LoadCache cache = LoadCache.openAt(root, 30, clock::get);
        Path artifact = temporary.resolve("artifact.jar");
        Files.write(artifact, new byte[]{4, 5, 6});
        String sha = cache.artifactSha256(artifact).orElseThrow();
        CacheKey key = new CacheKey(sha, "converter/1", "mappings/1");

        cache.store(key, sha, "class:expires", new byte[]{1});
        clock.advance(THIRTY_DAYS_SECONDS + 60);
        cache.store(key, sha, "class:stays", new byte[]{2});

        String output = sweep(cache);

        assertTrue(output.contains(CacheCodes.CACHE_SWEEP + " cleaned="), output);
        assertTrue(output.contains("expired=1"), "过期条目的栏必须单独出现：" + output);
        assertTrue(output.contains("corrupt=0"), "这一次没有坏记录，corrupt 栏必须是 0 而不是缺席：" + output);
        assertTrue(output.contains("orphan=0"), "孤儿临时文件栏必须存在（哪怕这次是 0）：" + output);
        assertTrue(output.contains("kept=1"), "留下的那一条必须计在 kept：" + output);
        assertEquals(1, entries(root).size(), "过期那条删掉、留下的那条还在");
    }

    private String sweep(LoadCache cache) {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            cache.sweep();
        } finally {
            System.setOut(original);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    private static List<Path> entries(Path root) throws IOException {
        List<Path> entries = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return entries;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(path -> path.getFileName().toString().endsWith(".lce")).forEach(entries::add);
        }
        entries.sort(Comparator.comparing(Path::toString));
        return entries;
    }
}
