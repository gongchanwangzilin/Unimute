package dev.unimute.convert;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 只读的模组制品视图：全部条目读入内存（模组制品很小），并提供确定性摘要。
 * 缺失条目一律抛出，不返回 null——避免调用方悄悄降级。
 *
 * <p>制品是不可信输入，因此展开前先做两遍判定，任何一遍不通过都以拒绝记录收尾（CLS-006），
 * 不做“先解压再说”的猜测：
 *
 * <ol>
 *   <li><b>中央目录元数据</b>：条目数、每个条目声明的解压尺寸与压缩尺寸、声明解压总量，全部只看
 *       中央目录；路径卫生也在这里判定。这一步不需要解压任何字节，所以压缩炸弹在展开前就被拦下。</li>
 *   <li><b>按配额流式读</b>：声明值可以撒谎，因此展开时按实际读到的字节数复算单条目与整包配额，
 *       超过配额立即停止，内存占用不会超过单条目上限。</li>
 * </ol>
 *
 * <p>整包不经过 {@code Files.readAllBytes}：摘要按流计算，条目按条目读。
 *
 * <p>配额（条目数 / 单条目 / 整包 / 压缩比）是本加载器的策略上限，不是 JAR 规范要求，因此配额拒绝
 * 一律归 {@code LOADER_DEFECT} 并在 detail 里写明“本加载器限额”；只有路径逃逸这类制品自身的规范违规
 * 才归 {@code MOD_DEFECT}。
 */
public final class SourceJar {

    /**
     * 单条目解压上限 32 MiB。真实语料里最大的单条目 3.88 MiB（create-fabric），素材包留足余量。
     */
    public static final int MAX_ENTRY_UNCOMPRESSED_BYTES = 32 * 1024 * 1024;

    /** 整包解压总量上限 256 MiB。真实语料里最大的整包 52.4 MiB（女仆），一个数量级的余量。 */
    public static final long MAX_ARCHIVE_UNCOMPRESSED_BYTES = 256L * 1024 * 1024;

    /** 中央目录条目数上限 40000。真实语料里最大的 24524 条（Steam n Rails）。 */
    public static final int MAX_ENTRY_COUNT = 40000;

    /** 单条目压缩比上限：解压后字节数 / 压缩后字节数。 */
    public static final long MAX_COMPRESSION_RATIO = 200;

    /**
     * 压缩比只对解压后达到这个体量的条目生效。小条目（图标、单行配置）的压缩比天然可以远超 200，
     * 对它们判压缩比属于误杀；压缩炸弹的杀伤力全部来自“小输入换大输出”的大条目。
     */
    public static final int COMPRESSION_RATIO_MIN_UNCOMPRESSED_BYTES = 8 * 1024 * 1024;

    public static final String CODE_ENTRY_COUNT_EXCEEDED = "ARTIFACT_ENTRY_COUNT_EXCEEDED";
    public static final String CODE_ENTRY_TOO_LARGE = "ARTIFACT_ENTRY_TOO_LARGE";
    public static final String CODE_ARCHIVE_LIMIT_EXCEEDED = "ARTIFACT_ARCHIVE_LIMIT_EXCEEDED";
    public static final String CODE_COMPRESSION_RATIO_EXCEEDED = "ARTIFACT_COMPRESSION_RATIO_EXCEEDED";
    public static final String CODE_ENTRY_PATH_ESCAPES = "ARTIFACT_ENTRY_PATH_ESCAPES";

    /**
     * 四条配额的上限值是我们自己的策略，不是 JAR 规范要求：超过它们的是“本加载器不收”，
     * 不是“这个制品坏了”。因此配额拒绝一律归 LOADER_DEFECT（CLS-004），与路径穿越那种制品自身问题区分开。
     */
    private static final String QUOTA_COMPONENT = "artifact-quota-policy";
    private static final String QUOTA_INVARIANT = "制品展开配额（条目数 " + MAX_ENTRY_COUNT + " / 单条目 "
            + MAX_ENTRY_UNCOMPRESSED_BYTES + " 字节 / 整包 " + MAX_ARCHIVE_UNCOMPRESSED_BYTES + " 字节 / 压缩比 "
            + MAX_COMPRESSION_RATIO + " 且仅对解压后 ≥ " + COMPRESSION_RATIO_MIN_UNCOMPRESSED_BYTES
            + " 字节的条目）是本加载器的策略上限；JAR 规范不设这些上限，超限只说明本加载器限额不允许它";

    private static final byte[] ZIP_LOCAL_FILE_HEADER = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] ZIP_EMPTY_ARCHIVE_HEADER = {0x50, 0x4B, 0x05, 0x06};

    private static final String ARTIFACT_SPEC = "JAR (ZIP) 容器规范";
    private static final String REFUSAL_CLAUSE = "CLS-006";
    private static final int READ_CHUNK = 64 * 1024;

    private final String fileName;
    private final long sizeBytes;
    private final String sha256;
    private final Map<String, byte[]> entries;

    private SourceJar(String fileName, long sizeBytes, String sha256, Map<String, byte[]> entries) {
        this.fileName = fileName;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.entries = entries;
    }

    /** 读取结果：要么是制品视图，要么是一条结构化拒绝记录。 */
    public sealed interface Outcome {
        record Opened(SourceJar jar) implements Outcome {}

        record Refused(LoadRefusal refusal) implements Outcome {}
    }

    /** 配额或路径卫生判定失败时的异常形态，供只接受 {@link SourceJar} 的既有调用方使用。 */
    public static final class ArtifactRefusal extends IOException {

        private static final long serialVersionUID = 1L;

        private final transient LoadRefusal refusal;

        ArtifactRefusal(LoadRefusal refusal) {
            super(refusal.toString());
            this.refusal = refusal;
        }

        public LoadRefusal refusal() {
            return refusal;
        }
    }

    /**
     * 按配额与路径卫生读取制品：拒绝时不抛异常，返回携带拒绝码的记录。
     *
     * @throws IOException 制品不存在、不可读或不是合法 ZIP 容器
     */
    public static Outcome read(Path jarPath) throws IOException {
        String fileName = jarPath.getFileName().toString();
        long sizeBytes = Files.size(jarPath);
        if (!isZipContainer(jarPath)) {
            return new Outcome.Opened(new SourceJar(fileName, sizeBytes, sha256OfFile(jarPath), Map.of()));
        }
        try (ZipFile zip = new ZipFile(jarPath.toFile(), StandardCharsets.UTF_8)) {
            List<ZipEntry> stored = new ArrayList<>();
            Enumeration<? extends ZipEntry> enumeration = zip.entries();
            while (enumeration.hasMoreElements()) {
                stored.add(enumeration.nextElement());
            }
            Optional<LoadRefusal> budget = metadataRefusal(fileName, stored);
            if (budget.isPresent()) {
                return new Outcome.Refused(budget.get());
            }
            String sha256 = sha256OfFile(jarPath);
            Map<String, byte[]> contents = new LinkedHashMap<>();
            long readTotal = 0;
            for (ZipEntry entry : stored) {
                if (entry.isDirectory()) {
                    continue;
                }
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                long entryBytes = 0;
                try (InputStream in = zip.getInputStream(entry)) {
                    byte[] chunk = new byte[READ_CHUNK];
                    int count = in.read(chunk);
                    while (count != -1) {
                        entryBytes += count;
                        if (entryBytes > MAX_ENTRY_UNCOMPRESSED_BYTES) {
                            return new Outcome.Refused(refuseQuota(
                                    fileName,
                                    CODE_ENTRY_TOO_LARGE,
                                    entry.getName(),
                                    "条目 " + entry.getName() + " 实际解压已超过 " + entryBytes + " 字节，超过本加载器限额 "
                                            + MAX_ENTRY_UNCOMPRESSED_BYTES + " 字节，中央目录声明值不可信"));
                        }
                        if (readTotal + entryBytes > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                            return new Outcome.Refused(refuseQuota(
                                    fileName,
                                    CODE_ARCHIVE_LIMIT_EXCEEDED,
                                    entry.getName(),
                                    "解压到这里已累计 " + (readTotal + entryBytes) + " 字节，超过本加载器限额 "
                                            + MAX_ARCHIVE_UNCOMPRESSED_BYTES + " 字节，拒绝继续展开"));
                        }
                        buffer.write(chunk, 0, count);
                        count = in.read(chunk);
                    }
                }
                contents.put(entry.getName(), buffer.toByteArray());
                readTotal += entryBytes;
            }
            return new Outcome.Opened(new SourceJar(fileName, sizeBytes, sha256, contents));
        }
    }

    /**
     * 既有调用方的入口：与 {@link #read(Path)} 判定完全一致，拒绝时抛出携带拒绝记录的异常。
     */
    public static SourceJar open(Path jarPath) throws IOException {
        Outcome outcome = read(jarPath);
        if (outcome instanceof Outcome.Opened opened) {
            return opened.jar();
        }
        if (outcome instanceof Outcome.Refused refused) {
            throw new ArtifactRefusal(refused.refusal());
        }
        throw new IllegalStateException("制品读取只能返回 Opened 或 Refused，实际 " + outcome);
    }

    /** 只看中央目录的判定：条目数、路径卫生、声明尺寸、声明压缩比、声明解压总量。 */
    private static Optional<LoadRefusal> metadataRefusal(String fileName, List<ZipEntry> stored) {
        if (stored.size() > MAX_ENTRY_COUNT) {
            return Optional.of(refuseQuota(
                    fileName,
                    CODE_ENTRY_COUNT_EXCEEDED,
                    "中央目录条目数 " + stored.size(),
                    "中央目录条目数 " + stored.size() + " 超过本加载器限额 " + MAX_ENTRY_COUNT + "，拒绝按整包展开"));
        }
        long declaredTotal = 0;
        for (ZipEntry entry : stored) {
            if (escapesArtifactRoot(entry.getName())) {
                return Optional.of(refuse(
                        fileName,
                        CODE_ENTRY_PATH_ESCAPES,
                        entry.getName(),
                        "条目路径 " + entry.getName() + " 可以逃出制品根目录（../、绝对路径、盘符或反斜杠），拒绝展开"));
            }
            if (entry.isDirectory()) {
                continue;
            }
            long declared = entry.getSize();
            if (declared > MAX_ENTRY_UNCOMPRESSED_BYTES) {
                return Optional.of(refuseQuota(
                        fileName,
                        CODE_ENTRY_TOO_LARGE,
                        entry.getName(),
                        "条目 " + entry.getName() + " 声明解压后 " + declared + " 字节，超过本加载器限额 "
                                + MAX_ENTRY_UNCOMPRESSED_BYTES + " 字节"));
            }
            if (compressionRatioExceeded(declared, entry.getCompressedSize())) {
                return Optional.of(refuseQuota(
                        fileName,
                        CODE_COMPRESSION_RATIO_EXCEEDED,
                        entry.getName(),
                        "条目 " + entry.getName() + " 解压 " + declared + " 字节只占压缩后 " + entry.getCompressedSize()
                                + " 字节，超过本加载器限额（压缩比 " + MAX_COMPRESSION_RATIO + "，对解压后 ≥ "
                                + COMPRESSION_RATIO_MIN_UNCOMPRESSED_BYTES + " 字节的条目生效）"));
            }
            if (declared > 0) {
                declaredTotal += declared;
            }
            if (declaredTotal > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                return Optional.of(refuseQuota(
                        fileName,
                        CODE_ARCHIVE_LIMIT_EXCEEDED,
                        "中央目录声明解压总量",
                        "中央目录声明解压总量已累计 " + declaredTotal + " 字节，超过本加载器限额 "
                                + MAX_ARCHIVE_UNCOMPRESSED_BYTES + " 字节"));
            }
        }
        return Optional.empty();
    }

    /**
     * 内容是否 ZIP 容器。不是 ZIP 的制品按零条目呈现，这是 {@code dev.unimute.host.LoaderMain} 已声明的判决形态：
     * 非 zip 属于「制品有问题」而不是 IO 故障，由 {@code LoaderPipeline} 以缺少元数据的码拒绝；这里若抛
     * IO 异常就把一次拒绝变成了环境错误。
     */
    private static boolean isZipContainer(Path jarPath) throws IOException {
        byte[] header = new byte[ZIP_LOCAL_FILE_HEADER.length];
        try (InputStream in = Files.newInputStream(jarPath)) {
            if (in.readNBytes(header, 0, header.length) < header.length) {
                return false;
            }
        }
        return Arrays.equals(header, ZIP_LOCAL_FILE_HEADER) || Arrays.equals(header, ZIP_EMPTY_ARCHIVE_HEADER);
    }

    /** 条目名指向制品之外：绝对路径、盘符、反斜杠或 {@code ..} 段。 */
    private static boolean escapesArtifactRoot(String name) {
        if (name.isEmpty()) {
            return false;
        }
        if (name.startsWith("/") || name.indexOf('\\') >= 0) {
            return true;
        }
        if (name.length() >= 2 && Character.isLetter(name.charAt(0)) && name.charAt(1) == ':') {
            return true;
        }
        for (String segment : name.split("/", -1)) {
            if (segment.equals("..")) {
                return true;
            }
        }
        return false;
    }

    private static boolean compressionRatioExceeded(long uncompressed, long compressed) {
        if (uncompressed < COMPRESSION_RATIO_MIN_UNCOMPRESSED_BYTES) {
            return false;
        }
        if (compressed <= 0) {
            return true;
        }
        return uncompressed > MAX_COMPRESSION_RATIO * compressed;
    }

    /** 制品自身的问题（路径逃逸）：定位到制品内部，归 MOD_DEFECT。 */
    private static LoadRefusal refuse(String fileName, String code, String location, String detail) {
        return Refusals.refuse(new FailureClassifier.Draft(
                code,
                fileName,
                REFUSAL_CLAUSE,
                detail,
                new Attribution.SingleModArtifact(fileName, ARTIFACT_SPEC, List.of(location))));
    }

    /**
     * 配额超限：上限值是我们定的，制品本身没有违反 JAR 规范，因此归 LOADER_DEFECT，
     * 与“这个制品坏了”分开记；detail 里明写“本加载器限额”，审计者不必回读常量。
     */
    private static LoadRefusal refuseQuota(String fileName, String code, String location, String detail) {
        return Refusals.refuse(new FailureClassifier.Draft(
                code,
                fileName,
                REFUSAL_CLAUSE,
                detail + "（本加载器限额，不是 JAR 规范要求）",
                new Attribution.LoaderInternal(QUOTA_COMPONENT, QUOTA_INVARIANT, true)));
    }

    /** 摘要按流计算，不把整包读进内存。 */
    private static String sha256OfFile(Path jarPath) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("运行环境缺少 SHA-256 实现", e);
        }
        try (InputStream in = new DigestInputStream(Files.newInputStream(jarPath), digest)) {
            in.transferTo(OutputStream.nullOutputStream());
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    public String fileName() {
        return fileName;
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public String sha256() {
        return sha256;
    }

    public boolean has(String entry) {
        return entries.containsKey(entry);
    }

    /** 缺失即抛出：调用方必须把它转成拒绝记录，不能当成“空内容”。 */
    public byte[] requireEntry(String entry) {
        byte[] bytes = entries.get(entry);
        if (bytes == null) {
            throw new NoSuchElementException("制品 " + fileName + " 缺少条目: " + entry);
        }
        return bytes;
    }

    public Set<String> entryNames() {
        return new TreeSet<>(entries.keySet());
    }
}
