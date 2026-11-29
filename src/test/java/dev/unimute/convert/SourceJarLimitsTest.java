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
 * <p>样本全部现场合成：只有合成样本才能把「16 MiB 单条目」「5000 条目」「压缩比 200」这些阈值
 * 精确地压在两侧，并且测试自身不能因为样本而 OOM（超大条目按块写入，不整体驻留内存）。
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
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind(), "配额是本加载器的策略上限，不是制品缺陷");
        assertTrue(refused.refusal().detail().contains("assets/huge.bin"), refused.refusal().detail());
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
    }

    /**
     * 压缩比只在地板（{@link SourceJar#COMPRESSION_RATIO_FLOOR_BYTES}）之上判定：样本必须超过地板，
     * 否则它测的是「小文件压缩比」，而那条判据已被 8 MiB 地板显式排除（合规的 1 MiB 描述文本不得被拒）。
     */
    @Test
    void refusesEntryWhoseCompressionRatioIsAboveTheLimit(@TempDir Path directory) throws IOException {
        long payload = SourceJar.COMPRESSION_RATIO_FLOOR_BYTES + MEBI;
        Path jar = writeJar(directory, "bomb.jar", zip -> {
            zip.putNextEntry(new ZipEntry("assets/zeros.bin"));
            byte[] block = new byte[MEBI];
            long remaining = payload;
            while (remaining > 0) {
                int count = (int) Math.min(block.length, remaining);
                zip.write(block, 0, count);
                remaining -= count;
            }
            zip.closeEntry();
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_COMPRESSION_RATIO_EXCEEDED, refused.refusal().code());
        assertTrue(refused.refusal().detail().contains("assets/zeros.bin"), refused.refusal().detail());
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
        assertTrue(
                refused.refusal().detail().contains(String.valueOf(SourceJar.MAX_ENTRY_COUNT + 1)),
                refused.refusal().detail());
    }

    /**
     * 整包总量预算（{@link SourceJar#MAX_ARCHIVE_UNCOMPRESSED_BYTES}）必须真的挂在展开循环上：
     * 每个条目都在单条目限额之内，但累计解压超过整包限额就要拒绝。
     *
     * <p>样本刻意用低于压缩比地板（{@link SourceJar#COMPRESSION_RATIO_FLOOR_BYTES}）的高压缩条目，
     * 这样被触发的判据只能是整包预算，而不是单条目大小或压缩比——一条用例只钉一条判据。
     */
    @Test
    void refusesArchiveWhoseActualTotalExceedsTheBudgetAtTheCompressionFloor(@TempDir Path directory)
            throws IOException {
        int entryBytes = (int) (SourceJar.COMPRESSION_RATIO_FLOOR_BYTES / 2);
        int entries = (int) (SourceJar.MAX_ARCHIVE_UNCOMPRESSED_BYTES / entryBytes) + 1;
        Path jar = writeJar(directory, "total-budget.jar", zip -> {
            for (int index = 0; index < entries; index++) {
                zip.putNextEntry(new ZipEntry("assets/block-" + index + ".bin"));
                zip.write(new byte[entryBytes]);
                zip.closeEntry();
            }
        });

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ARCHIVE_LIMIT_EXCEEDED, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind(), "整包预算是我方策略上限，不是制品缺陷");
        assertTrue(
                refused.refusal().detail().contains(String.valueOf(SourceJar.MAX_ARCHIVE_UNCOMPRESSED_BYTES)),
                refused.refusal().detail());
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
    void treatsNonZipContentAsAnUnreadableArtifact(@TempDir Path directory) throws IOException {
        Path notAZip = directory.resolve("broken.jar");
        Files.writeString(notAZip, "这不是 zip", StandardCharsets.UTF_8);

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(notAZip));

        assertEquals(SourceJar.CODE_ARTIFACT_UNREADABLE, refused.refusal().code());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind());
        assertTrue(
                refused.refusal().detail().contains("不是 ZIP 容器"),
                "理由必须说明头部不是容器，而不是让下游报「模组没写元数据」: " + refused.refusal().detail());
    }

    @Test
    void refusesTruncatedZipAsUnreadableInsteadOfZeroEntries(@TempDir Path directory) throws IOException {
        Path jar = writeJar(directory, "truncated.jar", zip -> {
            zip.putNextEntry(new ZipEntry("fabric.mod.json"));
            zip.write("{\"schemaVersion\":1}".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        });
        byte[] whole = Files.readAllBytes(jar);
        Path half = directory.resolve("half.jar");
        Files.write(half, java.util.Arrays.copyOf(whole, whole.length / 2));

        SourceJar.Outcome outcome = SourceJar.read(half);

        SourceJar.Outcome.Refused refused = assertInstanceOf(
                SourceJar.Outcome.Refused.class, outcome, "半截 zip 必须以结构化拒绝收尾，不能抛未捕获异常");
        assertEquals(SourceJar.CODE_ARTIFACT_UNREADABLE, refused.refusal().code());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind());
        assertTrue(
                refused.refusal().detail().contains("ZIP 结构损坏"),
                "理由必须点名结构损坏: " + refused.refusal().detail());
    }

    /** 现场写 jar：样本按块写入，测试自身不会因为「超限样本」而占用同等内存。 */
    private interface EntryWriter {
        void write(ZipOutputStream zip) throws IOException;
    }

    /**
     * 解压后远小于压缩比地板的条目不做压缩比判定：合规的高压缩比小文件必须放行。
     *
     * <p>反方向（超过地板就按比例拒）由 {@link #refusesEntryWhoseCompressionRatioIsAboveTheLimit} 看守；
     * 两条一起才把「地板」这个数钉死——只留拒绝方向时，把地板删掉或改成 0 仍然全绿。
     */
    @Test
    void acceptsSmallHighlyCompressibleEntryBelowTheRatioThreshold(@TempDir Path directory) throws IOException {
        long payload = 1024L * 1024;
        Path jar = writeJar(directory, "small-compressible.jar", zip -> {
            zip.putNextEntry(new ZipEntry("assets/description.txt"));
            byte[] block = new byte[64 * 1024];
            long remaining = payload;
            while (remaining > 0) {
                int count = (int) Math.min(block.length, remaining);
                zip.write(block, 0, count);
                remaining -= count;
            }
            zip.closeEntry();
        });

        long onDisk = Files.size(jar);
        assertTrue(
                payload / Math.max(1L, onDisk) > SourceJar.MAX_COMPRESSION_RATIO,
                "样本本身必须是高压缩比的，否则这条测不到地板豁免: 解压 " + payload + " 落盘 " + onDisk);
        assertTrue(
                payload <= SourceJar.COMPRESSION_RATIO_FLOOR_BYTES,
                "样本必须落在地板之下，否则它会先被压缩比判据覆盖");

        SourceJar.Outcome.Opened opened = assertInstanceOf(
                SourceJar.Outcome.Opened.class,
                SourceJar.read(jar),
                "解压后不足 " + SourceJar.COMPRESSION_RATIO_FLOOR_BYTES + " 字节的条目不受压缩比判定约束，"
                        + "合规的小文本不得被误杀");
        assertTrue(opened.jar().entryNames().contains("assets/description.txt"), "条目应被完整读出");
    }

    /**
     * 平铺 jar（无嵌套）的整包预算：中央目录声明的解压总量超过 256 MiB 必须拒绝。
     *
     * <p>取值刻意卡在两条判据之间——单条 30 MiB 低于单条目上限，十条合计 300 MiB 高于整包上限——
     * 这样命中的只能是总量判据，不会和单条目判据混淆。
     */
    @Test
    void refusesArchiveWhoseDeclaredTotalExceedsTheBudget(@TempDir Path directory) throws IOException {
        int entries = 10;
        int declaredPerEntry = (int) (30L * MEBI);
        // 每条实体数据写 200 KiB 随机字节：声明的 30 MiB 与实际压缩后体积之比约 150 倍，低于压缩比上限，
        // 这样先命中的只能是整包总量判据，而不是压缩比判据。
        byte[] block = new byte[200 * 1024];
        new Random(20261131L).nextBytes(block);
        Path jar = writeJar(directory, "declared-total.jar", zip -> {
            for (int index = 0; index < entries; index++) {
                zip.putNextEntry(new ZipEntry("assets/part-" + index + ".bin"));
                zip.write(block);
                zip.closeEntry();
            }
        });

        assertTrue(
                (long) declaredPerEntry * entries > SourceJar.MAX_ARCHIVE_UNCOMPRESSED_BYTES,
                "声明的解压总量必须超过整包预算，否则这条测的不是总量上限");
        assertTrue(
                declaredPerEntry < SourceJar.MAX_ENTRY_UNCOMPRESSED_BYTES,
                "单条声明必须低于单条目上限，否则先命中的是单条目判据");

        byte[] raw = Files.readAllBytes(jar);
        int patched = 0;
        for (int offset : centralHeaderOffsets(raw)) {
            writeIntLittleEndian(raw, offset + 24, declaredPerEntry);
            patched++;
        }
        assertEquals(entries, patched, "样本应有 " + entries + " 个中央目录条目");
        Files.write(jar, raw);

        SourceJar.Outcome.Refused refused = assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ARCHIVE_LIMIT_EXCEEDED, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind(), "配额是本加载器的策略上限，不是制品缺陷");
    }

    private static Path writeJar(Path directory, String fileName, EntryWriter writer) throws IOException {
        Path jar = directory.resolve(fileName);
        try (OutputStream file = Files.newOutputStream(jar);
                ZipOutputStream zip = new ZipOutputStream(file, StandardCharsets.UTF_8)) {
            writer.write(zip);
        }
        return jar;
    }

    /** 全部中央目录条目头的偏移，按出现顺序；样本条目极少，顺序扫描足够且能覆盖多条目情形。 */
    private static List<Integer> centralHeaderOffsets(byte[] raw) {
        byte[] signature = {0x50, 0x4B, 0x01, 0x02};
        List<Integer> offsets = new ArrayList<>();
        for (int start = 0; start + signature.length <= raw.length; start++) {
            boolean match = true;
            for (int offset = 0; offset < signature.length && match; offset++) {
                match = raw[start + offset] == signature[offset];
            }
            if (match) {
                offsets.add(start);
            }
        }
        return offsets;
    }

    /** 中央目录条目头签名；从尾部往前找，避免命中压缩数据里偶然出现的同样字节。 */
    private static int lastIndexOfCentralHeader(byte[] raw) {
        byte[] signature = {0x50, 0x4B, 0x01, 0x02};
        for (int start = raw.length - signature.length; start >= 0; start--) {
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
