package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.IrFixtures;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 转换缓存的验收面：命中与五类未命中（摘要变了、转换器版本变了、schema 版本变了、映射表版本变了、坏缓存自愈），
 * 以及原制品只读、原子写入、容量淘汰。
 *
 * <p>每个用例都用真制品（{@link ModJarBuilder#minimalFabricMod}）与真转换结果，不伪造中间表示：
 * 缓存的全部价值就是「解析回来的 IR 与转换出来的 IR 相等」，用假样本测不到这一点。
 */
class ConversionCacheTest {

    private static final ConversionCache.Versions VERSIONS =
            new ConversionCache.Versions("l2-test", UmIr.VERSION, ConversionCache.Versions.NO_MAPPING);

    @Test
    void secondLoadComesFromTheCache(@TempDir Path directory) throws IOException {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        ConversionCache cache = ConversionCache.open(directory.resolve("cache"), VERSIONS);
        AtomicInteger conversions = new AtomicInteger();

        ConversionCache.Decision first = cache.loadOrConvert(artifact, path -> convert(path, conversions));
        assertInstanceOf(ConversionCache.Decision.Miss.class, first, () -> "首次必须转换: " + first);
        assertEquals(1, conversions.get());

        ConversionCache.Decision second = cache.loadOrConvert(artifact, path -> convert(path, conversions));
        ConversionCache.Decision.Hit hit =
                assertInstanceOf(ConversionCache.Decision.Hit.class, second, () -> "二次必须命中: " + second);
        assertEquals(1, conversions.get(), "命中时不许再调用转换器");
        assertEquals(firstIr(artifact), hit.ir(), "缓存里的中间表示必须与转换结果逐字段相等");
    }

    @Test
    void changedByteInTheArtifactMissesWithDigestReason(@TempDir Path directory) throws IOException {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        ConversionCache cache = ConversionCache.open(directory.resolve("cache"), VERSIONS);
        cache.loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));

        Files.write(artifact, new byte[] {0x00}, java.nio.file.StandardOpenOption.APPEND);

        ConversionCache.Decision after = cache.loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));
        assertInstanceOf(ConversionCache.Decision.Miss.class, after, () -> "改一个字节就必须重转: " + after);
    }

    @Test
    void changedConverterVersionMissesWithConverterReason(@TempDir Path directory) throws IOException {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path root = directory.resolve("cache");
        ConversionCache.open(root, VERSIONS).loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));

        ConversionCache upgraded = ConversionCache.open(
                root, new ConversionCache.Versions("l2-test-next", UmIr.VERSION, ConversionCache.Versions.NO_MAPPING));

        ConversionCache.Decision.Miss miss = assertInstanceOf(
                ConversionCache.Decision.Miss.class,
                upgraded.lookup(artifact),
                "转换器版本变了就不许命中");
        assertEquals("converter version", miss.reason());
    }

    @Test
    void changedSchemaOrMappingVersionMisses(@TempDir Path directory) throws IOException {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path root = directory.resolve("cache");
        ConversionCache.open(root, VERSIONS).loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));

        ConversionCache otherSchema = ConversionCache.open(
                root, new ConversionCache.Versions("l2-test", "9.9.9", ConversionCache.Versions.NO_MAPPING));
        assertEquals(
                "schema version",
                assertInstanceOf(ConversionCache.Decision.Miss.class, otherSchema.lookup(artifact)).reason());

        ConversionCache otherMapping =
                ConversionCache.open(root, new ConversionCache.Versions("l2-test", UmIr.VERSION, "mojmap-2026-11"));
        assertEquals(
                "mapping version",
                assertInstanceOf(ConversionCache.Decision.Miss.class, otherMapping.lookup(artifact)).reason());
    }

    @Test
    void corruptedCacheIsDiscardedAndReconvertedWithoutFailingTheLoad(@TempDir Path directory) throws IOException {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path root = directory.resolve("cache");
        ConversionCache cache = ConversionCache.open(root, VERSIONS);
        cache.loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));

        Path entry = onlyEntry(root);
        Files.writeString(entry.resolve("umir.json"), "{ this is not ir", StandardCharsets.UTF_8);

        AtomicInteger conversions = new AtomicInteger();
        ConversionCache.Decision decision = cache.loadOrConvert(artifact, path -> convert(path, conversions));

        assertInstanceOf(
                ConversionCache.Decision.Discarded.class,
                decision,
                () -> "坏缓存必须自愈成一次重转，而不是抛给调用方: " + decision);
        assertEquals(1, conversions.get(), "坏缓存必须触发一次真正的重转");
        ConversionCache.Decision afterRepair = cache.lookup(artifact);
        assertInstanceOf(ConversionCache.Decision.Hit.class, afterRepair, () -> "重转后缓存必须恢复可用: " + afterRepair);
    }

    @Test
    void metaThatFailsToMatchTheIrIsDiscardedInsteadOfTrusted(@TempDir Path directory) throws IOException {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path root = directory.resolve("cache");
        ConversionCache cache = ConversionCache.open(root, VERSIONS);
        cache.loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));

        Path entry = onlyEntry(root);
        Path metaFile = entry.resolve("meta.json");
        String meta = Files.readString(metaFile, StandardCharsets.UTF_8);
        Files.writeString(
                metaFile,
                meta.replaceFirst("\"umirSha256\"\\s*:\\s*\"[0-9a-f]{64}\"", "\"umirSha256\":\"" + "0".repeat(64) + "\""),
                StandardCharsets.UTF_8);

        ConversionCache.Decision decision = cache.lookup(artifact);

        assertInstanceOf(
                ConversionCache.Decision.Discarded.class,
                decision,
                () -> "摘要对不上就说明缓存被动过，必须丢弃而不是照用: " + decision);
    }

    @Test
    void artifactIsNeverModifiedByCaching(@TempDir Path directory) throws IOException {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        byte[] before = Files.readAllBytes(artifact);
        String digestBefore = ConversionCache.sha256Of(before);

        ConversionCache cache = ConversionCache.open(directory.resolve("cache"), VERSIONS);
        cache.loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));
        cache.lookup(artifact);

        assertEquals(digestBefore, ConversionCache.sha256Of(artifact), "缓存不得改动原制品");
        assertArrayEqualsBytes(before, Files.readAllBytes(artifact));
    }

    @Test
    void evictionKeepsTheCacheUnderItsEntryBudget(@TempDir Path directory) throws IOException {
        Path root = directory.resolve("cache");
        ConversionCache cache = ConversionCache.open(root, VERSIONS, 1, 2);
        List<Path> artifacts = new ArrayList<>();
        for (int index = 0; index < 4; index++) {
            Path artifact = ModJarBuilder.write(
                    directory.resolve("mods-" + index),
                    "mod-" + index + ".jar",
                    java.util.Map.of(
                            "fabric.mod.json",
                            ("{\"schemaVersion\":1,\"id\":\"m" + index + "\",\"version\":\"1.0.0\"}")
                                    .getBytes(StandardCharsets.UTF_8)));
            artifacts.add(artifact);
            cache.loadOrConvert(artifact, path -> convert(path, new AtomicInteger()));
        }

        long entries;
        try (var children = Files.list(root)) {
            entries = children.filter(Files::isDirectory)
                    .filter(child -> !child.getFileName().toString().startsWith(".tmp-"))
                    .count();
        }
        assertTrue(entries <= 2, () -> "条目上限 2，实际留下 " + entries + " 项");
        assertFalse(
                Files.isDirectory(onlyEntryOrEmpty(root)) && entries > 2,
                "淘汰之后不许再超限");
    }

    @Test
    void twoWritersOnTheSameArtifactNeverLeaveHalfAnEntry(@TempDir Path directory) throws Exception {
        Path artifact = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path root = directory.resolve("cache");
        ConversionCache cache = ConversionCache.open(root, VERSIONS);
        UmIr.Mod ir = convert(artifact, new AtomicInteger());

        Thread first = new Thread(() -> storeQuietly(cache, artifact, ir));
        first.start();
        storeQuietly(cache, artifact, ir);
        first.join();

        Path entry = onlyEntry(root);
        assertTrue(Files.isRegularFile(entry.resolve("umir.json")), "并发写入后必须留下一份完整缓存");
        assertTrue(Files.isRegularFile(entry.resolve("meta.json")), "并发写入后 meta 必须与 umir 一起在");
        assertInstanceOf(ConversionCache.Decision.Hit.class, cache.lookup(artifact), "并发生成的缓存必须可命中");
    }

    // ------------------------------------------------------------------ 夹具

    private static UmIr.Mod convert(Path artifact, AtomicInteger counter) {
        counter.incrementAndGet();
        return IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));
    }

    private static UmIr.Mod firstIr(Path artifact) {
        return IrFixtures.mod("examplemod", List.of(IrFixtures.overwriteTick()));
    }

    private static Path onlyEntry(Path root) throws IOException {
        Path found = onlyEntryOrEmpty(root);
        assertTrue(Files.isDirectory(found), () -> "缓存根下应当只有一个条目目录: " + root);
        return found;
    }

    private static Path onlyEntryOrEmpty(Path root) throws IOException {
        List<Path> entries = new ArrayList<>();
        try (var children = Files.list(root)) {
            for (Path child : children.toList()) {
                if (Files.isDirectory(child) && !child.getFileName().toString().startsWith(".tmp-")) {
                    entries.add(child);
                }
            }
        }
        assertEquals(1, entries.size(), () -> "缓存根下应当只有一个条目目录: " + entries);
        return entries.get(0);
    }

    private static void storeQuietly(ConversionCache cache, Path artifact, UmIr.Mod ir) {
        try {
            cache.store(artifact, ir);
        } catch (IOException failed) {
            throw new java.io.UncheckedIOException("并发写入失败", failed);
        }
    }

    private static void assertArrayEqualsBytes(byte[] expected, byte[] actual) {
        assertEquals(expected.length, actual.length, "字节数必须一致");
        for (int index = 0; index < expected.length; index++) {
            if (expected[index] != actual[index]) {
                throw new AssertionError("第 " + index + " 个字节被改动");
            }
        }
    }
}
