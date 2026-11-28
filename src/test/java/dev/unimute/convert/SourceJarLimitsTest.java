package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 制品加固：畸形 jar（压缩炸弹、路径穿越）必须在展开时被拒绝码拦下，而不是让 OOM 或写到制品外的路径逃逸。
 *
 * <p>样本全部现场合成：只有合成样本才能把「32 MiB 单条目」「40000 条目」「256 MiB 整包」
 * 「压缩比 200 且只对 ≥ 8 MiB 条目生效」这些阈值精确地压在两侧，并且测试自身不能因为样本而 OOM
 * （超大条目按块写入，不整体驻留内存；整包配额用篡改中央目录声明值的方式压线）。
 *
 * <p>归因口径：四条配额上限是本加载器的策略，超过它们归 {@code LOADER_DEFECT} 且 detail 写明“本加载器限额”；
 * 路径逃逸是制品自身的规范违规，仍归 {@code MOD_DEFECT}。
 */
class SourceJarLimitsTest {

    private static final int MEBI = 1024 * 1024;

    @Test
    void refusesEntryPathThatEscapesArtifactRoot(@TempDir Path directory) throws IOException {
        Path jar = writeJar(directory, "traversal.jar", zip -> {
            zip.putNextEntry(new ZipEntry("com/example/mod/ExampleMod.class"));
            zip.write(new byte[] {1, 2, 3});
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry("META-INF/../../outside/Evil.class"));
            zip.write(new byte[] {4, 5, 6});
            zip.closeEntry();
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ENTRY_PATH_ESCAPES, refused.refusal().code());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind());
        assertTrue(
                refused.refusal().detail().contains("META-INF/../../outside/Evil.class"),
                "拒绝理由必须点名逃逸条目，不能只说「路径非法」: " + refused.refusal().detail());
    }

    @Test
    void refusesEntryPathThatIsAbsolute(@TempDir Path directory) throws IOException {
        Path jar = writeJar(directory, "absolute.jar", zip -> {
            zip.putNextEntry(new ZipEntry("/etc/passwd"));
            zip.write("root".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ENTRY_PATH_ESCAPES, refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("/etc/passwd"), refused.refusal().detail());
    }

    @Test
    void refusesEntryPathThatCarriesADriveLetter(@TempDir Path directory) throws IOException {
        Path jar = writeJar(directory, "drive.jar", zip -> {
            zip.putNextEntry(new ZipEntry("C:/Windows/System32/evil.dll"));
            zip.write(new byte[] {7});
            zip.closeEntry();
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ENTRY_PATH_ESCAPES, refused.refusal().code());
    }

    @Test
    void refusesEntryLargerThanTheSingleEntryBudget(@TempDir Path directory) throws IOException {
        long payload = SourceJar.MAX_ENTRY_UNCOMPRESSED_BYTES + MEBI;
        Path jar = writeJar(directory, "oversized.jar", zip -> {
            zip.putNextEntry(new ZipEntry("assets/huge.bin"));
            Random random = new Random(20261129L);
            byte[] block = new byte[64 * 1024];
            long remaining = payload;
            while (remaining > 0) {
                random.nextBytes(block);
                int count = (int) Math.min(block.length, remaining);
                zip.write(block, 0, count);
                remaining -= count;
            }
            zip.closeEntry();
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ENTRY_TOO_LARGE, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind(), "配额是我们定的策略上限，不是制品缺陷");
        assertTrue(refused.refusal().detail().contains("assets/huge.bin"), refused.refusal().detail());
        assertTrue(
                refused.refusal().detail().contains("本加载器限额"),
                "配额拒绝必须写明这是本加载器限额: " + refused.refusal().detail());
    }

    @Test
    void refusesWhenTheCentralDirectoryLiesAboutTheEntrySize(@TempDir Path directory) throws IOException {
        Path jar = writeJar(directory, "lying-central-directory.jar", zip -> {
            zip.putNextEntry(new ZipEntry("assets/huge.bin"));
            Random random = new Random(20261130L);
            byte[] block = new byte[64 * 1024];
            long remaining = SourceJar.MAX_ENTRY_UNCOMPRESSED_BYTES + MEBI;
            while (remaining > 0) {
                random.nextBytes(block);
                int count = (int) Math.min(block.length, remaining);
                zip.write(block, 0, count);
                remaining -= count;
            }
            zip.closeEntry();
        });

        byte[] raw = Files.readAllBytes(jar);
        int central = lastIndexOfCentralHeader(raw);
        assertTrue(central > 0, "样本必须有中央目录");
        writeIntLittleEndian(raw, central + 24, 8);
        Files.write(jar, raw);

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(
                SourceJar.CODE_ENTRY_TOO_LARGE,
                refused.refusal().code(),
                "中央目录声明 8 字节也必须按实际读到的字节数判超限: " + refused.refusal().detail());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
    }

    @Test
    void refusesEntryWhoseCompressionRatioIsAboveTheLimit(@TempDir Path directory) throws IOException {
        long payload = SourceJar.COMPRESSION_RATIO_MIN_UNCOMPRESSED_BYTES + MEBI;
        Path jar = writeJar(directory, "bomb.jar", zip -> {
            zip.putNextEntry(new ZipEntry("assets/zeros.bin"));
            writeZeroBlocks(zip, payload);
            zip.closeEntry();
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_COMPRESSION_RATIO_EXCEEDED, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertTrue(refused.refusal().detail().contains("assets/zeros.bin"), refused.refusal().detail());
        assertTrue(refused.refusal().detail().contains("本加载器限额"), refused.refusal().detail());
    }

    /** 压缩比只对 ≥ 8 MiB 的条目生效：1 MiB 全零条目的压缩比远超 200，但它是正常素材包的常态。 */
    @Test
    void acceptsSmallHighlyCompressibleEntryBelowTheRatioThreshold(@TempDir Path directory) throws IOException {
        Path jar = writeJar(directory, "small-zeros.jar", zip -> {
            zip.putNextEntry(new ZipEntry("assets/zeros.bin"));
            writeZeroBlocks(zip, MEBI);
            zip.closeEntry();
        });

        SourceJar.Outcome.Opened opened = assertInstanceOf(SourceJar.Outcome.Opened.class, SourceJar.read(jar));

        assertTrue(opened.jar().has("assets/zeros.bin"));
        assertEquals(MEBI, opened.jar().requireEntry("assets/zeros.bin").length);
    }

    @Test
    void refusesArchiveWithMoreEntriesThanTheBudget(@TempDir Path directory) throws IOException {
        Path jar = writeJar(directory, "many-entries.jar", zip -> {
            for (int index = 0; index <= SourceJar.MAX_ENTRY_COUNT; index++) {
                zip.putNextEntry(new ZipEntry("entries/" + index + ".txt"));
                zip.closeEntry();
            }
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ENTRY_COUNT_EXCEEDED, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertTrue(
                refused.refusal().detail().contains(String.valueOf(SourceJar.MAX_ENTRY_COUNT + 1)),
                refused.refusal().detail());
        assertTrue(refused.refusal().detail().contains("本加载器限额"), refused.refusal().detail());
    }

    /**
     * 整包配额：真写 256 MiB 会让测试自己先 OOM，因此压的是<b>中央目录的声明值</b>——每个条目声明
     * 8 MiB - 8 KiB（低于压缩比生效线，绕过压缩比判定）而实际只有几十字节，33 个即超过 256 MiB。
     * 判定发生在展开之前，正是这条配额要拦的形态。
     */
    @Test
    void refusesArchiveWhoseDeclaredTotalExceedsTheBudget(@TempDir Path directory) throws IOException {
        int entries = (int) (SourceJar.MAX_ARCHIVE_UNCOMPRESSED_BYTES / declaredPerEntry()) + 2;
        Path jar = writeJar(directory, "fat-archive.jar", zip -> {
            for (int index = 0; index < entries; index++) {
                zip.putNextEntry(new ZipEntry("assets/part-" + index + ".bin"));
                zip.write(new byte[] {1, 2, 3, 4});
                zip.closeEntry();
            }
        });
        byte[] raw = Files.readAllBytes(jar);
        for (int offset : centralDirectoryHeaderOffsets(raw)) {
            writeIntLittleEndian(raw, offset + 24, declaredPerEntry());
        }
        Files.write(jar, raw);

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ARCHIVE_LIMIT_EXCEEDED, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
        assertTrue(refused.refusal().detail().contains("本加载器限额"), refused.refusal().detail());
        assertTrue(
                refused.refusal().detail().contains(String.valueOf(SourceJar.MAX_ARCHIVE_UNCOMPRESSED_BYTES)),
                refused.refusal().detail());
    }

    /** 声明值：紧贴压缩比生效线之下（8 MiB - 8 KiB），这样整包配额是唯一会被触发的上限。 */
    private static int declaredPerEntry() {
        return SourceJar.COMPRESSION_RATIO_MIN_UNCOMPRESSED_BYTES - 8 * 1024;
    }

    @Test
    void opensAWellFormedArtifactAndKeepsDigestAndEntries(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory);

        SourceJar.Outcome.Opened opened =
                assertInstanceOf(SourceJar.Outcome.Opened.class, SourceJar.read(jar));
        SourceJar sourceJar = opened.jar();

        assertEquals(Files.size(jar), sourceJar.sizeBytes());
        assertEquals(sha256(Files.readAllBytes(jar)), sourceJar.sha256());
        assertEquals(SourceJar.open(jar).sha256(), sourceJar.sha256(), "open 与 read 的判定与摘要必须一致");
        assertTrue(sourceJar.has("fabric.mod.json"));
        assertEquals(
                ModJarBuilder.MINIMAL_METADATA,
                new String(sourceJar.requireEntry("fabric.mod.json"), StandardCharsets.UTF_8));
        assertTrue(sourceJar.entryNames().contains("com/example/mod/ExampleMod.class"));
    }

    /** 非 ZIP 内容不是 IO 故障：按零条目呈现，由调用方以缺少元数据的码拒绝（LoaderMain 的既有判决）。 */
    @Test
    void treatsNonZipContentAsAnArtifactWithNoEntries(@TempDir Path directory) throws IOException {
        Path notAZip = directory.resolve("broken.jar");
        Files.writeString(notAZip, "这不是 zip", StandardCharsets.UTF_8);

        SourceJar.Outcome.Opened opened =
                assertInstanceOf(SourceJar.Outcome.Opened.class, SourceJar.read(notAZip));

        assertTrue(opened.jar().entryNames().isEmpty(), "非 zip 制品没有条目可展开");
        assertEquals(Files.size(notAZip), opened.jar().sizeBytes());
        assertEquals(sha256(Files.readAllBytes(notAZip)), opened.jar().sha256());
    }

    /** 现场写 jar：样本按块写入，测试自身不会因为「超限样本」而占用同等内存。 */
    private interface EntryWriter {
        void write(ZipOutputStream zip) throws IOException;
    }

    private static Path writeJar(Path directory, String fileName, EntryWriter writer) throws IOException {
        Path jar = directory.resolve(fileName);
        try (OutputStream file = Files.newOutputStream(jar);
                ZipOutputStream zip = new ZipOutputStream(file, StandardCharsets.UTF_8)) {
            writer.write(zip);
        }
        return jar;
    }

    /** 按块写入全零内容：样本自身不占同等内存。 */
    private static void writeZeroBlocks(ZipOutputStream zip, long bytes) throws IOException {
        byte[] block = new byte[64 * 1024];
        long remaining = bytes;
        while (remaining > 0) {
            int count = (int) Math.min(block.length, remaining);
            zip.write(block, 0, count);
            remaining -= count;
        }
    }

    /** 最后一个中央目录条目头的偏移；从尾部往前找，避免命中压缩数据里偶然出现的同样字节。 */
    private static int lastIndexOfCentralHeader(byte[] raw) {
        return lastHeaderAtOrBefore(raw, raw.length - 1);
    }

    /**
     * 全部中央目录条目头的偏移：从 EOCD（{@code PK\x05\x06}）读出条目数与目录起点后顺序遍历，
     * 每条固定头 46 字节 + 变长名字/extra/comment。不靠扫描签名，因此不会命中字节数据里的同样四字节。
     */
    private static List<Integer> centralDirectoryHeaderOffsets(byte[] raw) {
        int eocd = endOfCentralDirectory(raw);
        int count = readShortLittleEndian(raw, eocd + 10);
        int cursor = readIntLittleEndian(raw, eocd + 16);
        List<Integer> offsets = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            offsets.add(cursor);
            int nameLength = readShortLittleEndian(raw, cursor + 28);
            int extraLength = readShortLittleEndian(raw, cursor + 30);
            int commentLength = readShortLittleEndian(raw, cursor + 32);
            cursor += 46 + nameLength + extraLength + commentLength;
        }
        return offsets;
    }

    private static int endOfCentralDirectory(byte[] raw) {
        byte[] signature = {0x50, 0x4B, 0x05, 0x06};
        for (int start = raw.length - 22; start >= 0; start--) {
            boolean match = true;
            for (int offset = 0; offset < signature.length && match; offset++) {
                match = raw[start + offset] == signature[offset];
            }
            if (match) {
                return start;
            }
        }
        throw new IllegalStateException("样本必须带中央目录结束记录（EOCD）");
    }

    private static int readIntLittleEndian(byte[] raw, int offset) {
        int value = 0;
        for (int index = 0; index < 4; index++) {
            value |= (raw[offset + index] & 0xFF) << (8 * index);
        }
        return value;
    }

    private static int readShortLittleEndian(byte[] raw, int offset) {
        return (raw[offset] & 0xFF) | ((raw[offset + 1] & 0xFF) << 8);
    }

    private static int lastHeaderAtOrBefore(byte[] raw, int limit) {
        byte[] signature = {0x50, 0x4B, 0x01, 0x02};
        for (int start = limit - signature.length + 1; start >= 0; start--) {
            boolean match = true;
            for (int offset = 0; offset < signature.length && match; offset++) {
                match = raw[start + offset] == signature[offset];
            }
            if (match) {
                return start;
            }
        }
        return -1;
    }

    private static void writeIntLittleEndian(byte[] raw, int offset, int value) {
        for (int index = 0; index < 4; index++) {
            raw[offset + index] = (byte) ((value >>> (8 * index)) & 0xFF);
        }
    }

    private static String sha256(byte[] raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("运行环境缺少 SHA-256 实现", e);
        }
    }
}
