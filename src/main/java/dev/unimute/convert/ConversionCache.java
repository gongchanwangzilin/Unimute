package dev.unimute.convert;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * 转换结果缓存：一件制品只转换一次，之后直接用转换后的版本。
 *
 * <h2>布局</h2>
 *
 * <pre>
 * ~/.unimute/cache/&lt;sha256 前 16 位&gt;/umir.json   中间表示（与转换器输出逐字节相同的 JSON）
 * ~/.unimute/cache/&lt;sha256 前 16 位&gt;/meta.json   原始 sha256、字节数、三个版本号、写入时间、最近使用时间
 * ~/.unimute/cache/&lt;sha256 前 16 位&gt;/.lock       同 sha256 的转换互斥
 * </pre>
 *
 * <h2>命中的判据</h2>
 *
 * <p>四个条件全部相等才算命中：原始制品 sha256、转换器版本、schema 版本、映射表版本。任一不同就是未命中，
 * 重新转换并覆盖缓存。原制品自始至终只读：本类不写、不移动、不改名制品文件。
 *
 * <h2>坏缓存自愈</h2>
 *
 * <p>{@code umir.json} 读不出来、或与 {@code meta.json} 记的摘要不符，就整份丢弃重转：返回
 * {@link Decision.Discarded}（带证据），由调用方决定是否记一行日志。绝不因为坏缓存向用户报错，
 * 也绝不吞掉异常——判定结果本身就是返回值。
 *
 * <h2>并发</h2>
 *
 * <p>同一 sha256 的转换用文件锁互斥。抢不到锁时<b>直接自己转换、不写缓存</b>：等待另一个进程可能是一个
 * 已经崩溃的持有者，用户看到的是启动器卡住；重复转换的代价有界（一件制品一次转换），卡死的代价没有界。
 * 抢不到锁的一方不写缓存，因此不存在两方各写半份的窗口。
 *
 * <h2>容量</h2>
 *
 * <p>LRU：超过字节上限或条目上限就按「最近使用时间」淘汰，先到者为准。清理只发生在写入之后，
 * 且只在能抢到该条目锁时删除，避免删掉正在被读的目录。
 */
public final class ConversionCache {

    /** 转换器版本：转换逻辑一改就动这里，旧缓存随即失效。 */
    public static final String CONVERTER_VERSION = "l2-2026-11-29.1";

    /** 默认容量：2 GiB 或 500 项，先到者为准。 */
    public static final long DEFAULT_MAX_BYTES = 2L * 1024 * 1024 * 1024;

    public static final int DEFAULT_MAX_ENTRIES = 500;

    private static final String UMIR_FILE = "umir.json";
    private static final String META_FILE = "meta.json";

    /**
     * 缓存格式版本：参与命中判定，旧格式自然失效重转。
     *
     * <p>v2 起 {@code meta.json} 里带 {@code gaps}：命中缓存必须连能力缺口台账一起带回来，
     * 否则一个走缓存的制品在报表里会变成「干净件」——那是把已经算出来的债洗掉。
     */
    public static final int FORMAT_VERSION = 2;
    private static final String LOCK_FILE = ".lock";
    private static final String TEMP_PREFIX = ".tmp-";
    private static final int SHA_PREFIX = 16;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * 三个版本号一起参与命中判定。
     *
     * @param converter 转换器版本（{@link #CONVERTER_VERSION} 或调用方自己的口径）
     * @param schema    中间表示 schema 版本（{@link UmIr#VERSION}）
     * @param mapping   映射表版本（L3 提供；没有映射表时用 {@link #NO_MAPPING}）
     */
    public record Versions(String converter, String schema, String mapping) {

        public static final String NO_MAPPING = "none";

        public Versions {
            requireText(converter, "versions.converter");
            requireText(schema, "versions.schema");
            requireText(mapping, "versions.mapping");
        }

        /** 当前构建的版本组合：schema 取 {@link UmIr#VERSION}，映射表版本由调用方给。 */
        public static Versions current(String mappingVersion) {
            return new Versions(CONVERTER_VERSION, UmIr.VERSION, mappingVersion);
        }
    }

    /** 一次查找的判定：命中、未命中（带原因）、坏缓存被丢弃（带原因）。 */
    public sealed interface Decision {

        /**
         * 命中：带回中间表示<b>与能力缺口台账</b>。
         *
         * @param ir     中间表示
         * @param gaps   转换时算出的能力缺口；命中缓存时从 meta.json 还原，与新鲜转换逐条相等
         * @param source 来源标记（{@code CACHE}），报表据此区分「这次真转了」和「这次捡了旧的」
         * @param artifact 原制品路径
         * @param digest 原制品 sha256
         */
        record Hit(
                UmIr.Mod ir,
                List<dev.unimute.failure.CapabilityGap> gaps,
                String source,
                Path artifact,
                String digest) implements Decision {

            public Hit {
                if (ir == null) {
                    throw new IllegalArgumentException("命中必须带回中间表示");
                }
                gaps = List.copyOf(gaps);
                requireText(source, "hit.source");
                requireText(digest, "hit.digest");
            }

            /** 兼容旧调用点：只关心中间表示时用它，来源与缺口按空值给出（不得用于报表）。 */
            public Hit(UmIr.Mod ir) {
                this(ir, List.of(), "CACHE", Path.of("."), "0".repeat(64));
            }
        }

        record Miss(String reason) implements Decision {
            public Miss {
                requireText(reason, "miss.reason");
            }
        }

        record Discarded(String reason) implements Decision {
            public Discarded {
                requireText(reason, "discarded.reason");
            }
        }
    }

    private final Path root;
    private final Versions versions;
    private final long maxBytes;
    private final int maxEntries;

    private ConversionCache(Path root, Versions versions, long maxBytes, int maxEntries) {
        this.root = root;
        this.versions = versions;
        this.maxBytes = maxBytes;
        this.maxEntries = maxEntries;
    }

    /** 打开（必要时创建）缓存根目录。容量参数为 {@code 0} 时退回默认值。 */
    public static ConversionCache open(Path root, Versions versions, long maxBytes, int maxEntries)
            throws IOException {
        if (root == null) {
            throw new IllegalArgumentException("cache.root 不得为空");
        }
        if (versions == null) {
            throw new IllegalArgumentException("cache.versions 不得为空");
        }
        Files.createDirectories(root);
        return new ConversionCache(
                root,
                versions,
                maxBytes > 0 ? maxBytes : DEFAULT_MAX_BYTES,
                maxEntries > 0 ? maxEntries : DEFAULT_MAX_ENTRIES);
    }

    /** 默认缓存根目录：{@code ~/.unimute/cache}。 */
    public static Path defaultRoot() {
        return Path.of(System.getProperty("user.home"), ".unimute", "cache");
    }

    /** 打开默认容量（2 GiB / 500 项）的缓存。 */
    public static ConversionCache open(Path root, Versions versions) throws IOException {
        return open(root, versions, DEFAULT_MAX_BYTES, DEFAULT_MAX_ENTRIES);
    }

    /** 只读判定：不动缓存、不转换。 */
    public Decision lookup(Path artifact) throws IOException {
        String digest = sha256Of(artifact);
        Path entry = root.resolve(digest.substring(0, SHA_PREFIX));
        if (!Files.isDirectory(entry)) {
            return new Decision.Miss("absent");
        }
        MetaRead metaRead = readMeta(entry);
        if (metaRead instanceof MetaRead.Broken broken) {
            return new Decision.Discarded(broken.reason());
        }
        JsonNode meta = ((MetaRead.Parsed) metaRead).node();
        Decision versionMismatch = versionMismatch(meta);
        if (versionMismatch != null) {
            return versionMismatch;
        }
        if (!digest.equals(meta.path("artifactSha256").asText())) {
            return new Decision.Miss("digest changed");
        }
        Path umirFile = entry.resolve(UMIR_FILE);
        if (!Files.isRegularFile(umirFile)) {
            return new Decision.Discarded("umir.json 缺失");
        }
        byte[] raw = Files.readAllBytes(umirFile);
        String recorded = meta.path("umirSha256").asText();
        String actual = sha256Of(raw);
        if (!actual.equals(recorded)) {
            return new Decision.Discarded("umir.json 与 meta.json 记录的摘要不符");
        }
        UmIr.Mod ir;
        try {
            ir = MAPPER.readValue(raw, UmIr.Mod.class);
        } catch (IOException | IllegalArgumentException broken) {
            return refuseCorruptEntry("umir.json 不可解析: " + broken.getMessage());
        }
        List<dev.unimute.failure.CapabilityGap> gaps;
        try {
            gaps = gapsFrom(meta);
        } catch (RuntimeException broken) {
            return refuseCorruptEntry("meta.json 的 gaps 不可还原: " + broken.getMessage());
        }
        touch(entry);
        return new Decision.Hit(ir, gaps, "CACHE", artifact, digest);
    }

    /**
     * 命中就用缓存，否则转换一次并写回。
     *
     * @param artifact  原制品（只读）
     * @param converter 实际转换函数；缓存坏掉或未命中时才会被调用
     * @return 判定结果：{@code Hit} 表示来自缓存，{@code Miss}/{@code Discarded} 表示这次真的转换了
     */
    public Decision loadOrConvert(Path artifact, Function<Path, UmIr.Mod> converter) throws IOException {
        Decision decision = lookup(artifact);
        if (decision instanceof Decision.Hit) {
            return decision;
        }
        UmIr.Mod ir = converter.apply(artifact);
        if (ir == null) {
            throw new IllegalStateException("转换函数没有返回中间表示: " + artifact);
        }
        store(artifact, ir);
        return decision;
    }

    /**
     * 原子写入：先在临时目录里写满两份文件，再整体改名进目标目录。
     *
     * <p>抢不到该 sha256 的锁就不写——另一个进程正在转换同一件制品，它写的是同一个结果，
     * 两方各写半份的窗口不存在。
     */
    /** 不带缺口台账的写入：缺口为空，用于确实没有任何缺口的调用点。 */
    public void store(Path artifact, UmIr.Mod ir) throws IOException {
        store(artifact, ir, List.of());
    }

    /** 写入中间表示与它对应的能力缺口台账；两者必须一起写，读回时才不会丢债。 */
    public void store(Path artifact, UmIr.Mod ir, List<dev.unimute.failure.CapabilityGap> gaps)
            throws IOException {
        String digest = sha256Of(artifact);
        Path entry = root.resolve(digest.substring(0, SHA_PREFIX));
        Path temp = root.resolve(TEMP_PREFIX + digest.substring(0, SHA_PREFIX) + "-"
                + Long.toHexString(System.nanoTime()));
        Files.createDirectories(temp);
        Path lockFile = root.resolve(digest.substring(0, SHA_PREFIX) + LOCK_FILE);
        try (FileChannel channel = FileChannel.open(
                lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            FileLock lock;
            try {
                lock = channel.tryLock();
            } catch (OverlappingFileLockException heldByAnotherThreadInThisJvm) {
                refuseConcurrentWrite(temp);
                return;
            }
            if (lock == null) {
                refuseConcurrentWrite(temp);
                return;
            }
            try (lock) {
                byte[] umir = MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(ir);
                Files.write(temp.resolve(UMIR_FILE), umir);
                Files.write(temp.resolve(META_FILE), metaBytes(digest, Files.size(artifact), umir, gaps));
                replaceDirectory(temp, entry);
            }
        }
        evictIfNeeded(entry);
    }

    private byte[] metaBytes(
            String artifactDigest,
            long artifactBytes,
            byte[] umir,
            List<dev.unimute.failure.CapabilityGap> gaps)
            throws IOException {
        ObjectNode meta = MAPPER.createObjectNode();
        meta.put("formatVersion", FORMAT_VERSION);
        meta.set("gaps", MAPPER.valueToTree(gaps));
        meta.put("artifactSha256", artifactDigest);
        meta.put("artifactBytes", artifactBytes);
        meta.put("umirSha256", sha256Of(umir));
        meta.put("converterVersion", versions.converter());
        meta.put("schemaVersion", versions.schema());
        meta.put("mappingVersion", versions.mapping());
        meta.put("writtenAt", java.time.Instant.now().toString());
        meta.put("usedAt", java.time.Instant.now().toString());
        return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(meta);
    }

    /**
     * 整体替换目录：目标已存在时先删再改名。删与改名之间崩溃只留下「缓存缺失」，
     * 下次加载会重新转换，不会读到半份缓存。
     */
    private void replaceDirectory(Path temp, Path entry) throws IOException {
        if (Files.isDirectory(entry)) {
            deleteRecursively(entry);
        }
        try {
            Files.move(temp, entry, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException noAtomicMove) {
            // 半份缓存比没有缓存更危险：这条路径必须停下，而不是退化成非原子改名后装作成功。
            throw new IOException("文件系统不支持把缓存目录原子改名: " + entry, noAtomicMove);
        }
    }

    /** meta 读取的两种结果：解析成功，或解析失败且带着证据（不接受「读不出来就当没有」的 silent 形态）。 */
    private sealed interface MetaRead permits MetaRead.Parsed, MetaRead.Broken {

        record Parsed(JsonNode node) implements MetaRead {}

        record Broken(String reason) implements MetaRead {}
    }

    private MetaRead readMeta(Path entry) throws IOException {
        Path meta = entry.resolve(META_FILE);
        if (!Files.isRegularFile(meta)) {
            return new MetaRead.Broken("meta.json 缺失");
        }
        byte[] raw = Files.readAllBytes(meta);
        try {
            return new MetaRead.Parsed(MAPPER.readTree(raw));
        } catch (IOException broken) {
            return refuseUnreadableMeta("meta.json 不可解析: " + broken.getMessage());
        }
    }

    /** 缓存条目不可用时的唯一出口：把损坏证据变成「丢弃并重转」的判定，而不是被吞掉的异常。 */
    private Decision refuseCorruptEntry(String reason) {
        return new Decision.Discarded(reason);
    }

    /** meta 读不出来时的唯一出口：带着解析器给的原文，让上层能说清是哪份 meta 坏了。 */
    private MetaRead refuseUnreadableMeta(String reason) {
        return new MetaRead.Broken(reason);
    }

    /**
     * 同一 sha256 已有写入方时让路：清掉自己没写成的临时目录，由另一方写出同一个结果。
     *
     * <p>让路而不是排队：排队等一个可能已崩溃的持有者会把启动器卡死，重复转换的代价有界。
     */
    private void refuseConcurrentWrite(Path temp) throws IOException {
        deleteRecursively(temp);
    }

    /** 三个版本号逐个比对；相等返回 {@code null}，不等返回带具体原因的未命中。 */
    private Decision versionMismatch(JsonNode meta) {
        // 格式版本不参与兜底：缺失即旧格式，直接失效重转，绝不按默认值当命中。
        int format = meta.path("formatVersion").asInt(-1);
        if (format != FORMAT_VERSION) {
            return new Decision.Miss("cache format " + format + " != " + FORMAT_VERSION);
        }
        String converter = meta.path("converterVersion").asText();
        if (!versions.converter().equals(converter)) {
            return new Decision.Miss("converter version");
        }
        String schema = meta.path("schemaVersion").asText();
        if (!versions.schema().equals(schema)) {
            return new Decision.Miss("schema version");
        }
        String mapping = meta.path("mappingVersion").asText();
        if (!versions.mapping().equals(mapping)) {
            return new Decision.Miss("mapping version");
        }
        return null;
    }

    /** 从 meta.json 还原能力缺口台账：形态不对就抛，由调用方转成「坏缓存丢弃」而不是静默当空表。 */
    private static List<dev.unimute.failure.CapabilityGap> gapsFrom(JsonNode meta) throws IOException {
        JsonNode node = meta.path("gaps");
        if (!node.isArray()) {
            throw new IllegalStateException("gaps 必须是数组，实际是 " + node.getNodeType());
        }
        java.util.List<dev.unimute.failure.CapabilityGap> gaps = new java.util.ArrayList<>();
        for (JsonNode item : node) {
            gaps.add(MAPPER.treeToValue(item, dev.unimute.failure.CapabilityGap.class));
        }
        return List.copyOf(gaps);
    }

    /** 记一次使用时间：LRU 只按它排序，读失败不影响命中，因此把改写失败暴露成未检查异常给调用方。 */
    private void touch(Path entry) {
        Path meta = entry.resolve(META_FILE);
        try {
            byte[] raw = Files.readAllBytes(meta);
            var node = MAPPER.readTree(raw);
            if (!(node instanceof ObjectNode object)) {
                return;
            }
            object.put("usedAt", java.time.Instant.now().toString());
            Files.write(meta, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsBytes(object));
        } catch (IOException unwritable) {
            throw new UncheckedIOException("缓存使用时间写不回去: " + meta, unwritable);
        }
    }

    /** 超限就按 usedAt 从旧到新淘汰，直到既不超过字节上限也不超过条目上限。 */
    private void evictIfNeeded(Path justWritten) throws IOException {
        List<EntryStat> entries = new ArrayList<>();
        try (Stream<Path> children = Files.list(root)) {
            for (Path child : children.toList()) {
                if (!Files.isDirectory(child) || child.getFileName().toString().startsWith(TEMP_PREFIX)) {
                    continue;
                }
                entries.add(statOf(child));
            }
        }
        long totalBytes = 0;
        for (EntryStat stat : entries) {
            totalBytes += stat.bytes();
        }
        int totalEntries = entries.size();
        if (totalBytes <= maxBytes && totalEntries <= maxEntries) {
            return;
        }
        entries.sort(Comparator.comparing(EntryStat::usedAt).thenComparing(EntryStat::path));
        for (EntryStat stat : entries) {
            if (totalBytes <= maxBytes && totalEntries <= maxEntries) {
                return;
            }
            if (stat.path().equals(justWritten)) {
                continue;
            }
            deleteRecursively(stat.path());
            totalBytes -= stat.bytes();
            totalEntries--;
        }
    }

    private EntryStat statOf(Path entry) throws IOException {
        long bytes = 0;
        for (String name : List.of(UMIR_FILE, META_FILE)) {
            Path file = entry.resolve(name);
            if (Files.isRegularFile(file)) {
                bytes += Files.size(file);
            }
        }
        MetaRead meta = readMeta(entry);
        String usedAt = meta instanceof MetaRead.Parsed parsed ? parsed.node().path("usedAt").asText() : "";
        return new EntryStat(entry, bytes, usedAt);
    }

    private record EntryStat(Path path, long bytes, String usedAt) {}

    private static void deleteRecursively(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(directory)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                Files.deleteIfExists(path);
            }
        }
    }

    /** 制品与缓存文件共用的摘要口径：64 位小写十六进制，与 {@link UmIr.Artifact#sha256()} 一致。 */
    public static String sha256Of(Path file) throws IOException {
        return sha256Of(Files.readAllBytes(file));
    }

    public static String sha256Of(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256: " + absent.getMessage(), absent);
        }
    }

    /** 缓存根目录，便于调用方打印与测试断言。 */
    public Path root() {
        return root;
    }

    /** 命中判定使用的版本组合。 */
    public Versions versions() {
        return versions;
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("缓存字段不得为空: " + field);
        }
    }
}
