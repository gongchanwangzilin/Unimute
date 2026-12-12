package dev.unimute.cache;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 加载缓存的判据（正反各一条）：
 *
 * <ul>
 *   <li>命中 / 未命中 / 制品 sha 变了当未命中；</li>
 *   <li>坏记录被删且带码；</li>
 *   <li>并发 / 重复写入不互相覆盖；</li>
 *   <li>TTL 到期被清且计数正确。</li>
 * </ul>
 */
class LoadCacheTest {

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

    private Path artifact(String name, byte[] content) throws IOException {
        Path artifact = temporary.resolve(name);
        Files.write(artifact, content);
        return artifact;
    }

    private static String sha(Path artifact) throws IOException {
        return CacheKey.sha256Hex(Files.readAllBytes(artifact));
    }

    private List<Path> entries(Path root) throws IOException {
        List<Path> files = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return files;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(path -> path.getFileName().toString().endsWith(".lce")).forEach(files::add);
        }
        return files;
    }

    private String withCapturedOutput(Runnable action) {
        PrintStream original = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            action.run();
        } finally {
            System.setOut(original);
        }
        return captured.toString(StandardCharsets.UTF_8);
    }

    @Test
    void storeThenFetchHits() throws IOException {
        Clock clock = new Clock();
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, clock::get);
        Path jar = artifact("a.jar", new byte[]{1, 2, 3});
        CacheKey key = new CacheKey(sha(jar), "converter/1", "mappings/1");
        byte[] payload = new byte[]{9, 8, 7};

        cache.store(key, sha(jar), "class:foo", payload);
        LoadCache.Lookup hit = cache.fetch(key, sha(jar), "class:foo");

        assertEquals(LoadCache.Status.HIT, hit.status());
        assertArrayEquals(payload, hit.payload());
        assertTrue(cache.statsLine().contains("hits=1"), cache.statsLine());
    }

    @Test
    void absentWhenNothingStored() throws IOException {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jar = artifact("a.jar", new byte[]{1});
        CacheKey key = new CacheKey(sha(jar), "converter/1", "mappings/1");

        assertEquals(LoadCache.Status.ABSENT, cache.fetch(key, sha(jar), "class:foo").status());
        assertTrue(entries(temporary.resolve("cache")).isEmpty(), "未命中不写任何东西");
    }

    @Test
    void artifactShaChangedIsAMiss() throws IOException {
        Clock clock = new Clock();
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, clock::get);
        Path jar = artifact("a.jar", new byte[]{1, 2, 3});
        String before = sha(jar);
        CacheKey key = new CacheKey(before, "converter/1", "mappings/1");
        cache.store(key, before, "class:foo", new byte[]{5});

        Files.write(jar, new byte[]{1, 2, 4});
        String after = sha(jar);
        assertEquals(LoadCache.Status.ARTIFACT_CHANGED, cache.fetch(key, after, "class:foo").status());

        LoadCache fresh = LoadCache.openAt(temporary.resolve("cache"), 30, clock::get);
        Optional<String> recomputed = fresh.artifactSha256(jar);
        assertTrue(recomputed.isPresent());
        assertEquals(after, recomputed.get(), "命中前重算的制品 sha 必须来自文件内容");
    }

    @Test
    void corruptRecordIsDeletedAndReported() throws IOException {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jar = artifact("a.jar", new byte[]{1});
        CacheKey key = new CacheKey(sha(jar), "converter/1", "mappings/1");
        cache.store(key, sha(jar), "class:foo", new byte[]{1, 2, 3});
        Path entry = entries(temporary.resolve("cache")).get(0);
        Files.write(entry, "话".getBytes(StandardCharsets.UTF_8));

        String artifactSha = sha(jar);
        String output = withCapturedOutput(() -> assertEquals(
                LoadCache.Status.CORRUPT, cache.fetch(key, artifactSha, "class:foo").status()));

        assertFalse(Files.exists(entry), "坏记录必须被删掉");
        assertTrue(output.contains(CacheCodes.CACHE_ENTRY_CORRUPT), output);
        assertTrue(cache.statsLine().contains("corrupt=1"), cache.statsLine());
    }

    @Test
    void payloadHashMismatchIsCorrupt() throws IOException {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jar = artifact("a.jar", new byte[]{1});
        CacheKey key = new CacheKey(sha(jar), "converter/1", "mappings/1");
        cache.store(key, sha(jar), "class:foo", new byte[]{1, 2, 3});
        Path entry = entries(temporary.resolve("cache")).get(0);
        byte[] bytes = Files.readAllBytes(entry);
        bytes[bytes.length - 1] = (byte) (bytes[bytes.length - 1] ^ 0x7f);
        Files.write(entry, bytes);

        LoadCache.Lookup lookup = cache.fetch(key, sha(jar), "class:foo");
        assertEquals(LoadCache.Status.CORRUPT, lookup.status());
        assertFalse(Files.exists(entry));
    }

    @Test
    void versionsCoexistWithoutOverwriting() throws IOException {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jar = artifact("a.jar", new byte[]{1, 2});
        String sha = sha(jar);
        CacheKey oldKey = new CacheKey(sha, "converter/1", "mappings/1");
        CacheKey newKey = new CacheKey(sha, "converter/2", "mappings/1");
        CacheKey newMappings = new CacheKey(sha, "converter/1", "mappings/2");

        cache.store(oldKey, sha, "class:foo", new byte[]{1});
        cache.store(newKey, sha, "class:foo", new byte[]{2});
        cache.store(newMappings, sha, "class:foo", new byte[]{3});

        assertEquals(3, entries(temporary.resolve("cache")).size(), "不同键的记录必须并存");
        assertArrayEquals(new byte[]{1}, cache.fetch(oldKey, sha, "class:foo").payload());
        assertArrayEquals(new byte[]{2}, cache.fetch(newKey, sha, "class:foo").payload());
        assertArrayEquals(new byte[]{3}, cache.fetch(newMappings, sha, "class:foo").payload());
    }

    @Test
    void repeatedWriteOfTheSameKeyIsIdempotent() throws IOException {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jar = artifact("a.jar", new byte[]{1, 2});
        String sha = sha(jar);
        CacheKey key = new CacheKey(sha, "converter/1", "mappings/1");

        cache.store(key, sha, "class:foo", new byte[]{1});
        cache.store(key, sha, "class:foo", new byte[]{1});
        cache.store(key, sha, "class:foo", new byte[]{2});

        assertEquals(1, entries(temporary.resolve("cache")).size(), "同一个键只能有一条记录");
        assertArrayEquals(new byte[]{2}, cache.fetch(key, sha, "class:foo").payload(),
                "同键重复写入是替换，读到的是最后一次写下的完整载荷");
    }

    @Test
    void differentEntriesOfTheSameArtifactDoNotOverwriteEachOther() throws IOException {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jar = artifact("a.jar", new byte[]{1, 2});
        String sha = sha(jar);
        CacheKey key = new CacheKey(sha, "converter/1", "mappings/1");

        cache.store(key, sha, "class:a", new byte[]{10});
        cache.store(key, sha, "class:b", new byte[]{20});

        assertEquals(2, entries(temporary.resolve("cache")).size());
        assertArrayEquals(new byte[]{10}, cache.fetch(key, sha, "class:a").payload());
        assertArrayEquals(new byte[]{20}, cache.fetch(key, sha, "class:b").payload());
    }

    @Test
    void concurrentWritesStayValidAndDistinct() throws Exception {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jarA = artifact("a.jar", new byte[]{1});
        Path jarB = artifact("b.jar", new byte[]{2});
        CacheKey keyA = new CacheKey(sha(jarA), "converter/1", "mappings/1");
        CacheKey keyB = new CacheKey(sha(jarB), "converter/1", "mappings/1");
        int writers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int index = 0; index < writers; index++) {
                int position = index;
                futures.add(pool.submit(() -> {
                    start.await();
                    CacheKey key = position % 2 == 0 ? keyA : keyB;
                    String sha = position % 2 == 0 ? keyA.artifactSha256() : keyB.artifactSha256();
                    cache.store(key, sha, "class:shared", new byte[]{(byte) position});
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(2, entries(temporary.resolve("cache")).size(), "两个键各一条，谁也不覆盖谁");
        LoadCache.Lookup first = cache.fetch(keyA, keyA.artifactSha256(), "class:shared");
        LoadCache.Lookup second = cache.fetch(keyB, keyB.artifactSha256(), "class:shared");
        assertEquals(LoadCache.Status.HIT, first.status());
        assertEquals(LoadCache.Status.HIT, second.status());
        assertEquals(1, first.payload().length);
        assertEquals(1, second.payload().length);
    }

    @Test
    void expiredEntriesAreSweptAndCounted() throws IOException {
        Clock clock = new Clock();
        Path root = temporary.resolve("cache");
        LoadCache cache = LoadCache.openAt(root, 30, clock::get);
        Path jar = artifact("a.jar", new byte[]{1});
        String sha = sha(jar);
        cache.store(new CacheKey(sha, "c", "m"), sha, "class:old", new byte[]{1});

        clock.advance(THIRTY_DAYS_SECONDS + 60);
        cache.store(new CacheKey(sha, "c", "m"), sha, "class:new", new byte[]{2});

        String output = withCapturedOutput(() -> assertEquals(new LoadCache.Sweep(1, 0, 0, 1), cache.sweep()));

        assertTrue(output.contains(CacheCodes.CACHE_SWEEP + " expired=1 corrupt=0 orphan=0 kept=1"), output);
        assertEquals(1, entries(root).size());
        assertTrue(cache.fetch(new CacheKey(sha, "c", "m"), sha, "class:new").hit());
    }

    @Test
    void fetchDeletesAnExpiredRecord() throws IOException {
        Clock clock = new Clock();
        Path root = temporary.resolve("cache");
        LoadCache cache = LoadCache.openAt(root, 30, clock::get);
        Path jar = artifact("a.jar", new byte[]{1});
        String sha = sha(jar);
        CacheKey key = new CacheKey(sha, "c", "m");
        cache.store(key, sha, "class:foo", new byte[]{1});

        clock.advance(THIRTY_DAYS_SECONDS + 1);
        String output = withCapturedOutput(() ->
                assertEquals(LoadCache.Status.EXPIRED, cache.fetch(key, sha, "class:foo").status()));

        assertTrue(output.contains(CacheCodes.CACHE_ENTRY_EXPIRED), output);
        assertTrue(entries(root).isEmpty(), "过期记录查到就删");
    }

    @Test
    void sweepRemovesCorruptAndKeepsValid() throws IOException {
        LoadCache cache = LoadCache.openAt(temporary.resolve("cache"), 30, () -> 1_700_000_000L);
        Path jar = artifact("a.jar", new byte[]{1});
        String sha = sha(jar);
        cache.store(new CacheKey(sha, "c", "m"), sha, "class:bad", new byte[]{1});
        cache.store(new CacheKey(sha, "c", "m"), sha, "class:good", new byte[]{2});
        List<Path> written = entries(temporary.resolve("cache"));
        assertEquals(2, written.size());
        Path corrupt = written.get(0);
        Files.write(corrupt, new byte[]{0, 0, 0});

        String output = withCapturedOutput(() -> assertEquals(new LoadCache.Sweep(0, 1, 0, 1), cache.sweep()));

        assertTrue(output.contains(CacheCodes.CACHE_SWEEP + " expired=0 corrupt=1 orphan=0 kept=1"), output);
        assertTrue(output.contains(CacheCodes.CACHE_ENTRY_CORRUPT), output);
        assertEquals(1, entries(temporary.resolve("cache")).size());
    }

    @Test
    void sweepOnMissingDirectoryIsAZeroLine() {
        LoadCache cache = LoadCache.openAt(temporary.resolve("nowhere"), 30, () -> 1_700_000_000L);
        String output = withCapturedOutput(() -> assertEquals(new LoadCache.Sweep(0, 0, 0, 0), cache.sweep()));
        assertTrue(output.contains(CacheCodes.CACHE_SWEEP + " expired=0 corrupt=0 orphan=0 kept=0"), output);
    }

    @Test
    void rootOverrideIsHonouredAndLeavesTheProductionDirectoryAlone() throws IOException {
        Path override = temporary.resolve("override-root");
        String previous = System.getProperty(LoadCache.ROOT_PROPERTY);
        System.setProperty(LoadCache.ROOT_PROPERTY, override.toString());
        try {
            assertEquals(override, LoadCache.defaultRoot(), "覆盖键必须决定根目录");
            assertEquals(
                    Path.of(System.getProperty("user.home"), ".unimute", "cache", "loads"),
                    LoadCache.productionRoot(),
                    "生产根不随覆盖键变化");
            LoadCache cache = LoadCache.open();
            assertEquals(override, cache.root());
            assertTrue(cache.overriddenRoot(), "覆盖根必须被标记（装配点据此不自动清理）");

            List<Path> productionBefore = entries(LoadCache.productionRoot());
            Path jar = artifact("override.jar", new byte[]{7});
            String sha = sha(jar);
            cache.store(new CacheKey(sha, "c", "m"), sha, "class:foo", new byte[]{1});
            assertEquals(1, entries(override).size(), "写入必须落在覆盖根里");
            assertEquals(
                    productionBefore,
                    entries(LoadCache.productionRoot()),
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
    void ttlComesFromTheConfigFile() throws IOException {
        Path root = temporary.resolve("cache");
        Files.createDirectories(root);
        Files.writeString(root.resolve(LoadCache.CONFIG_FILE),
                LoadCache.CONFIG_TTL_DAYS + "=1\n", StandardCharsets.UTF_8);
        LoadCache cache = LoadCache.open(root, () -> 1_700_000_000L);
        assertEquals(1, cache.ttlDays(), "TTL 取自 config.properties 的 " + LoadCache.CONFIG_TTL_DAYS);

        Path jar = artifact("a.jar", new byte[]{1});
        String sha = sha(jar);
        cache.store(new CacheKey(sha, "c", "m"), sha, "class:foo", new byte[]{1});
        assertEquals(LoadCache.Status.HIT,
                cache.fetch(new CacheKey(sha, "c", "m"), sha, "class:foo").status());
    }
}
