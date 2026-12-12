package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CodeLabels;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/**
 * {@code SourceJar} 的配额码身份：<b>每条拒绝印出来的码必须是码表里那一条、有玩家文案、归因为加载器自身。</b>
 *
 * <p>为什么要单独立这条用例：这五条码此前是 {@code SourceJar} 自己类里的五个字面量，五个值一个都不在
 * {@code Refusals.declaredCodes()} 里——闸门是在的，身份是分叉的。后果有两个，报表上都看得见：
 * 玩家看到的拒绝没有文案（{@link CodeLabels#require} 查不到），按码聚合的那一栏恒为 0 或掉进「其它」。
 * 所以每条码三向一起断言：拒绝行里的码 = 常量值 = 标签能查到，并且 tally 里有这一行。
 *
 * <p>正例各一条：正常包必须放行（限额判据不许把正常制品一起判死——那是本仓库最贵的一类误杀）。
 */
class SourceJarCodeIdentityTest {

    @Test
    void normalJarIsOpenedWithoutAnyRefusal() throws IOException {
        Path jar = writeJar("normal.jar", zip -> {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            zip.write("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("com/example/Mod.class"));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
        });
        SourceJar.Outcome outcome = SourceJar.read(jar);
        assertTrue(outcome instanceof SourceJar.Outcome.Opened, "正常包必须放行：" + outcome);
    }

    /** 穿越：归 MOD_DEFECT（制品要往我们目录外写），与配额那五条不是一种债。 */
    @Test
    void escapingEntryPathIsRefusedUnderTheRegisteredTraversalCode() throws IOException {
        Path jar = writeJar("escape.jar", zip -> {
            zip.putNextEntry(new ZipEntry("../outside/Evil.class"));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
        });
        assertRefusedUnder(jar, Refusals.MOD_ARCHIVE_PATH_TRAVERSAL, FailureKind.MOD_DEFECT,
                RefusalTally.Bucket.MOD_DEFECT);
    }

    @Test
    void entryCountOverLimitIsRefusedUnderItsOwnCode() throws IOException {
        Path jar = writeJar("many-entries.jar", zip -> {
            for (int index = 0; index <= SourceJar.MAX_ENTRY_COUNT; index++) {
                zip.putNextEntry(new ZipEntry("entries/" + index + ".txt"));
                zip.closeEntry();
            }
        });
        assertRefusedUnder(jar, Refusals.ARTIFACT_ENTRY_COUNT_EXCEEDED, FailureKind.LOADER_DEFECT,
                RefusalTally.Bucket.LOADER_DEFECT);
    }

    @Test
    void entryTooLargeIsRefusedUnderItsOwnCode() throws IOException {
        Path jar = writeJar("oversize.jar", zip -> writeZeros(zip, "assets/huge.bin",
                SourceJar.MAX_ENTRY_UNCOMPRESSED_BYTES + 1L));
        assertRefusedUnder(jar, Refusals.ARTIFACT_ENTRY_TOO_LARGE, FailureKind.LOADER_DEFECT,
                RefusalTally.Bucket.LOADER_DEFECT);
    }

    @Test
    void archiveTotalOverLimitIsRefusedUnderItsOwnCode() throws IOException {
        long perEntry = SourceJar.MAX_ENTRY_UNCOMPRESSED_BYTES;
        long entries = 1 + (SourceJar.MAX_ARCHIVE_UNCOMPRESSED_BYTES / perEntry);
        Path jar = writeJar("too-big-total.jar", zip -> {
            // 必须是**不可压缩**的字节：全零的大条目会先撞压缩比那一条，于是这条用例永远验不到总量闸。
            for (long index = 0; index < entries; index++) {
                writeNoise(zip, "assets/chunk-" + index + ".bin", perEntry, index);
            }
        });
        assertRefusedUnder(jar, Refusals.ARTIFACT_ARCHIVE_LIMIT_EXCEEDED, FailureKind.LOADER_DEFECT,
                RefusalTally.Bucket.LOADER_DEFECT);
    }

    @Test
    void compressionBombIsRefusedUnderItsOwnCode() throws IOException {
        Path jar = writeJar("bomb.jar", zip -> writeZeros(zip, "assets/zeros.bin",
                SourceJar.COMPRESSION_RATIO_FLOOR_BYTES + 1024L * 1024L));
        assertRefusedUnder(jar, Refusals.ARTIFACT_COMPRESSION_RATIO_EXCEEDED, FailureKind.LOADER_DEFECT,
                RefusalTally.Bucket.LOADER_DEFECT);
    }

    @Test
    void nestedDepthOverLimitIsRefusedUnderItsOwnCode() throws IOException {
        byte[] inner = jarBytes(zip -> {
            zip.putNextEntry(new ZipEntry("com/example/Deep.class"));
            zip.write(new byte[] {1});
            zip.closeEntry();
        });
        byte[] level = inner;
        for (int depth = 0; depth < SourceJar.MAX_NESTED_DEPTH + 1; depth++) {
            byte[] wrapped = level;
            level = jarBytes(zip -> {
                zip.putNextEntry(new ZipEntry("META-INF/jars/nested.jar"));
                zip.write(wrapped);
                zip.closeEntry();
            });
        }
        byte[] outer = level;
        Path jar = writeJar("deep.jar", zip -> {
            zip.putNextEntry(new ZipEntry("META-INF/jars/nested.jar"));
            zip.write(outer);
            zip.closeEntry();
        });
        assertRefusedUnder(jar, Refusals.ARTIFACT_NESTED_TOO_DEEP, FailureKind.LOADER_DEFECT,
                RefusalTally.Bucket.LOADER_DEFECT);
    }

    /**
     * 一条拒绝必须三向同时成立：印出来的码 = 常量值 = 标签表查得到，且 tally 里有这一行。
     *
     * <p>只断言码名会漏掉「码对了但没文案」——那种拒绝打到玩家脸上仍然是一个字符串。
     */
    private static void assertRefusedUnder(
            Path jar, String expectedCode, FailureKind expectedKind, RefusalTally.Bucket expectedBucket)
            throws IOException {
        SourceJar.Outcome outcome = SourceJar.read(jar);
        assertTrue(outcome instanceof SourceJar.Outcome.Refused, "这个包必须被拒，实际：" + outcome);
        LoadRefusal refusal = ((SourceJar.Outcome.Refused) outcome).refusal();
        assertEquals(expectedCode, refusal.code(), "拒绝行里的码必须是码表里那一条");
        assertEquals(expectedCode, CodeLabels.require(refusal.code()).code(), "每条码必须有玩家文案");
        assertEquals(expectedKind, refusal.kind(), "归因形态必须与这条码的债一致");
        assertEquals(expectedBucket, RefusalTally.bucketOf(refusal),
                "桶只有一个来源：RefusalTally.bucketOf（配额进 LOADER_DEFECT，不进 LOADER_SELF_DEFECT）");
        assertTrue(RefusalTally.of(List.of(refusal)).byCode().containsKey(expectedCode),
                "tally 必须按这个码聚合出一行，而不是掉进「其它」");
    }

    /** 不可压缩的字节（固定种子，可重复）：用于只该撞「总量」那一条闸的样本。 */
    private static void writeNoise(ZipOutputStream zip, String name, long bytes, long seed) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        java.util.Random random = new java.util.Random(seed);
        byte[] block = new byte[8192];
        long written = 0;
        while (written < bytes) {
            int chunk = (int) Math.min(block.length, bytes - written);
            random.nextBytes(block);
            zip.write(block, 0, chunk);
            written += chunk;
        }
        zip.closeEntry();
    }

    private static void writeZeros(ZipOutputStream zip, String name, long bytes) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        byte[] block = new byte[8192];
        long written = 0;
        while (written < bytes) {
            int chunk = (int) Math.min(block.length, bytes - written);
            zip.write(block, 0, chunk);
            written += chunk;
        }
        zip.closeEntry();
    }

    private interface ZipBody {
        void write(ZipOutputStream zip) throws IOException;
    }

    private static byte[] jarBytes(ZipBody body) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            body.write(zip);
        }
        return buffer.toByteArray();
    }

    private static Path writeJar(String name, ZipBody body) throws IOException {
        Path directory = Files.createTempDirectory("wp3b-sourcejar");
        Path jar = directory.resolve(name);
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
            body.write(zip);
        }
        return jar;
    }
}
