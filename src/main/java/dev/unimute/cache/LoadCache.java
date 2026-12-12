package dev.unimute.cache;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

/**
 * 内容寻址的加载缓存：键是 {@link CacheKey}（制品 sha256 + 转换器版本 + 映射版本），值是「同一输入下产物字节」。
 *
 * <h2>它不改变任何结论</h2>
 *
 * <p>命中只跳过「把同样的输入再算一遍」。未命中、记录坏了、过期、制品变了，一律按未命中继续走正常路径——
 * 缓存是加速器，不是判决依据。缓存元数据带 {@code created_at}（清理用），<b>载荷本身逐字节等于正常算出来的产物</b>，
 * 所以刷新缓存不会改变同一输入的转换结果（{@code created_at} 不进载荷，也不参与任何产物）。
 *
 * <h2>落盘布局</h2>
 *
 * <pre>
 * &lt;root&gt;/config.properties                        TTL 配置，键 {@value #CONFIG_TTL_DAYS}
 * &lt;root&gt;/&lt;ns[0..2]&gt;/&lt;ns&gt;/&lt;entryDigest&gt;.lce        一条记录（header + 载荷）
 * </pre>
 *
 * <p>{@code ns} 是 {@link CacheKey#directoryName()}：三要素的 sha256。不同的键落在不同目录，<b>互不覆盖</b>；
 * 同一个键、同一个条目重复写是原子替换，不产生第二条记录。
 *
 * <p>默认根目录在<b>用户目录下</b>（{@link #defaultRoot()}）：{@code ~/.unimute/cache/loads}。
 * 不写进仓库、不写进游戏目录——缓存是可删的加速物，不该混进任何被版本管理或玩家备份的树。
 *
 * <h2>命中前重算制品 sha</h2>
 *
 * <p>{@link #fetch} 不信记录里写的 sha：调用方必须先给本次制品的实际 sha256
 * （{@link #artifactSha256(Path)} 从文件内容重算，一个实例内按制品记忆一次），与键不一致就当未命中。
 * 「记录里写着 sha 就是它」正是缓存最容易被信任错的地方。
 *
 * <h2>坏记录不静默跳过</h2>
 *
 * <p>{@link #fetch} 与 {@link #sweep()} 读到读不回来的记录时：<b>删该条 + 带码记一行</b>
 * （{@link CacheCodes#CACHE_ENTRY_CORRUPT}），然后按未命中继续。
 * 「查不到」（{@link Status#ABSENT}）与「读坏了」（{@link Status#CORRUPT}）是两个状态、两个码，
 * 前者不产生逐条日志（一次启动成千上万次查询，逐条印会把日志淹掉），计数进 {@link #statsLine()}。
 *
 * <h2>清理</h2>
 *
 * <p>{@link #sweep()} 删过期记录、坏记录与被中断写入留下的临时文件，最后<b>只印一行分栏计数</b>：
 * {@code CACHE_SWEEP expired=N corrupt=K orphan=M kept=L}（不合并成一个「清了几条」）。
 * TTL 默认 {@value #DEFAULT_TTL_DAYS} 天，配置文件键 {@value #CONFIG_TTL_DAYS}，改成 {@code 0} 表示「下一次清理全删」。
 */
public final class LoadCache {

    /** TTL 默认值：30 天。 */
    public static final int DEFAULT_TTL_DAYS = 30;

    /** 配置文件（位于缓存根目录）。 */
    public static final String CONFIG_FILE = "config.properties";

    /** 配置文件里 TTL 的键名（天）。 */
    public static final String CONFIG_TTL_DAYS = "loadCache.ttlDays";

    /**
     * 缓存根目录的覆盖键（系统属性）：{@code -Dunimute.cache.dir=<目录>}。
     *
     * <p>生产默认是 {@code ~/.unimute/cache/loads}；覆盖键是给测试与调试用的——用例一律指到临时目录，
     * 绝不往用户家目录写文件。覆盖根之外的任何路径都不会被本类读写。
     */
    public static final String ROOT_PROPERTY = "unimute.cache.dir";

    private static final String MAGIC = "unimute-load-cache/1";

    private static final String ENTRY_SUFFIX = ".lce";

    private static final byte[] NO_PAYLOAD = new byte[0];

    private static final long SECONDS_PER_DAY = 86_400L;

    /** 临时文件（被中断的写入留下的）超过这个年龄才算垃圾：正在写的那一份是刚建的。 */
    private static final long TEMP_FILE_TTL_SECONDS = 3_600L;

    /** 一次查询的结局。{@code HIT} 之外都按未命中处理，但原因分开。 */
    public enum Status {
        /** 命中：载荷是完整且验过哈希的。 */
        HIT,
        /** 查不到：缓存里没有这一条。正常形态。 */
        ABSENT,
        /** 过期：删掉之后当未命中。 */
        EXPIRED,
        /** 读坏了 / 键对不上：删掉之后当未命中。 */
        CORRUPT,
        /** 制品内容与键不一致：当未命中，不读也不写记录。 */
        ARTIFACT_CHANGED,
        /** 制品读不出来：当未命中。 */
        ARTIFACT_UNREADABLE
    }

    /**
     * 一次查询的结果：状态 + 对应的码 + 载荷（只有 {@link Status#HIT} 时非空）。
     *
     * <p>每个状态都带码：调用方与日志按码聚合时，「查不到」与「读坏了」不会因为都写成「未命中」而混成一种。
     */
    public record Lookup(Status status, String code, byte[] payload) {
        public Lookup {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(payload, "payload");
        }

        public boolean hit() {
            return status == Status.HIT;
        }
    }

    /**
     * 一次清理的结果，分类计数（**不合并成一个数**）：
     *
     * <ul>
     *   <li>{@code expired}：超过 TTL 的条目；</li>
     *   <li>{@code corrupt}：读不回来的条目；</li>
     *   <li>{@code orphan}：被中断的写入留下的临时文件；</li>
     *   <li>{@code kept}：留下来还能用的条目（含删不掉的那些）。</li>
     * </ul>
     */
    public record Sweep(int expired, int corrupt, int orphan, int kept) {

        /** 删掉的总数（三栏之和）。只给自述用，报表读的是分栏。 */
        public int removed() {
            return expired + corrupt + orphan;
        }
    }

    private final Path root;
    private final boolean overriddenRoot;
    private final long ttlSeconds;
    private final LongSupplier clockSeconds;
    private final ConcurrentHashMap<Path, String> artifactDigests = new ConcurrentHashMap<>();
    private final AtomicInteger hits = new AtomicInteger();
    private final AtomicInteger misses = new AtomicInteger();
    private final AtomicInteger corrupt = new AtomicInteger();

    private LoadCache(Path root, boolean overriddenRoot, long ttlSeconds, LongSupplier clockSeconds) {
        this.root = root;
        this.overriddenRoot = overriddenRoot;
        this.ttlSeconds = ttlSeconds;
        this.clockSeconds = clockSeconds;
    }

    /**
     * 缓存根目录：{@code ~/.unimute/cache/loads}。
     *
     * <p>用户目录下、明确路径、与仓库和游戏目录都无关；整个目录可以随时手工删掉，删了只是下次重新算。
     */
    public static Path defaultRoot() {
        String override = System.getProperty(ROOT_PROPERTY, "").trim();
        if (!override.isEmpty()) {
            return Path.of(override);
        }
        return productionRoot();
    }

    /** 生产默认根目录（不看覆盖键）：{@code ~/.unimute/cache/loads}。 */
    public static Path productionRoot() {
        return Path.of(System.getProperty("user.home"), ".unimute", "cache", "loads");
    }

    /**
     * 按默认根目录与 {@value #CONFIG_FILE} 里的 TTL 打开缓存。
     *
     * <p>配置读不出来、值读不懂：用默认 TTL 并记一行码，<b>不因为配置文件坏了就停用缓存或中止加载</b>。
     */
    public static LoadCache open() {
        return open(defaultRoot(), LoadCache::epochSeconds);
    }

    /** 按指定根目录打开（TTL 仍取该目录下的 {@value #CONFIG_FILE}）；用例用它验证配置读法。 */
    static LoadCache open(Path root, LongSupplier clockSeconds) {
        Path config = root.resolve(CONFIG_FILE);
        int ttlDays = DEFAULT_TTL_DAYS;
        if (Files.isRegularFile(config)) {
            Properties properties = new Properties();
            try (InputStream input = Files.newInputStream(config)) {
                properties.load(input);
            } catch (IOException unreadable) {
                reportDefect(CacheCodes.CACHE_CONFIG_UNREADABLE,
                        "file=" + config + " detail=" + unreadable + " fallbackDays=" + DEFAULT_TTL_DAYS);
            }
            ttlDays = ttlDays(properties.getProperty(CONFIG_TTL_DAYS, ""), config);
        }
        return new LoadCache(root, root.equals(defaultRoot()), ttlDays * SECONDS_PER_DAY, clockSeconds);
    }

    /** 用例专用：指定根目录、TTL 与时钟，不读配置文件。 */
    static LoadCache openAt(Path root, int ttlDays, LongSupplier clockSeconds) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(clockSeconds, "clockSeconds");
        if (ttlDays < 0) {
            throw new IllegalArgumentException("ttlDays 不能为负：" + ttlDays);
        }
        return new LoadCache(root, root.equals(defaultRoot()), ttlDays * SECONDS_PER_DAY, clockSeconds);
    }

    /** 缓存根目录（装配点要在自述行里写出来，测试要断言隔离）。 */
    public Path root() {
        return root;
    }

    /** 根目录是否来自覆盖键：来自覆盖键时装配点不自动清理（谁配的目录谁负责清）。 */
    public boolean overriddenRoot() {
        return overriddenRoot;
    }

    /** 当前 TTL（天）。 */
    public long ttlDays() {
        return ttlSeconds / SECONDS_PER_DAY;
    }

    /**
     * 制品文件的实际 sha256（64 位十六进制）。一个实例内同一路径只算一次：制品的字节在一次加载里不变，
     * 而每个类都重算一遍等于把整只 jar 重读上千次。
     *
     * <p>这个值<b>来自文件内容</b>，不来自缓存记录——「命中前重算制品 sha」就是它。
     */
    public Optional<String> artifactSha256(Path artifact) {
        Objects.requireNonNull(artifact, "artifact");
        String known = artifactDigests.get(artifact);
        if (known != null) {
            return Optional.of(known);
        }
        try {
            String computed = sha256OfFile(artifact);
            artifactDigests.put(artifact, computed);
            return Optional.of(computed);
        } catch (IOException unreadable) {
            reportDefect(CacheCodes.CACHE_ARTIFACT_UNREADABLE,
                    "artifact=" + artifact + " detail=" + unreadable + " consequence=按未命中继续");
            return Optional.empty();
        }
    }

    /**
     * 查一条记录。
     *
     * @param key              内容寻址键
     * @param artifactSha256Now 本次制品的实际 sha256（{@link #artifactSha256(Path)} 的结果），不是记录里写的
     * @param entryName        条目名（同一个制品内的子身份，例如类名 + 该类字节的哈希）
     */
    public Lookup fetch(CacheKey key, String artifactSha256Now, String entryName) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(artifactSha256Now, "artifactSha256Now");
        Objects.requireNonNull(entryName, "entryName");
        if (!key.artifactSha256().equals(artifactSha256Now)) {
            misses.incrementAndGet();
            reportDefect(CacheCodes.CACHE_ARTIFACT_CHANGED, key.describe() + " entry=" + entryName
                    + " actual=" + artifactSha256Now + " consequence=按未命中继续，不读也不写记录");
            return new Lookup(Status.ARTIFACT_CHANGED, CacheCodes.CACHE_ARTIFACT_CHANGED, NO_PAYLOAD);
        }
        Path entry = entryFile(key, entryName);
        if (!Files.isRegularFile(entry)) {
            misses.incrementAndGet();
            return new Lookup(Status.ABSENT, CacheCodes.CACHE_ENTRY_ABSENT, NO_PAYLOAD);
        }
        Read read = read(entry);
        if (read instanceof Read.Bad bad) {
            corrupt.incrementAndGet();
            delete(entry, () -> "reason=" + bad.code() + " detail=" + bad.detail());
            return new Lookup(Status.CORRUPT, bad.code(), NO_PAYLOAD);
        }
        ParsedEntry stored = ((Read.Ok) read).entry();
        if (!stored.matches(key, entryName)) {
            corrupt.incrementAndGet();
            reportDefect(CacheCodes.CACHE_ENTRY_KEY_MISMATCH,
                    "entry=" + entry + " requested=" + key.describe() + " entryName=" + entryName
                            + " stored=" + stored.key.describe());
            delete(entry, () -> "reason=" + CacheCodes.CACHE_ENTRY_KEY_MISMATCH);
            return new Lookup(Status.CORRUPT, CacheCodes.CACHE_ENTRY_KEY_MISMATCH, NO_PAYLOAD);
        }
        long age = clockSeconds.getAsLong() - stored.createdEpochSecond;
        if (age > ttlSeconds) {
            misses.incrementAndGet();
            reportDefect(CacheCodes.CACHE_ENTRY_EXPIRED, "entry=" + entry + " created=" + stored.createdEpochSecond
                    + " ageSeconds=" + age + " ttlDays=" + ttlDays());
            delete(entry, () -> "reason=" + CacheCodes.CACHE_ENTRY_EXPIRED);
            return new Lookup(Status.EXPIRED, CacheCodes.CACHE_ENTRY_EXPIRED, NO_PAYLOAD);
        }
        hits.incrementAndGet();
        return new Lookup(Status.HIT, CacheCodes.CACHE_HIT, stored.payload());
    }

    /**
     * 写一条记录。制品 sha 与键不一致时<b>不写</b>（记一行码）：把别的制品的记录写到这个键上，
     * 下次命中就是把错误内容喂给正常输入。
     */
    public void store(CacheKey key, String artifactSha256Now, String entryName, byte[] payload) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(artifactSha256Now, "artifactSha256Now");
        Objects.requireNonNull(entryName, "entryName");
        Objects.requireNonNull(payload, "payload");
        if (!key.artifactSha256().equals(artifactSha256Now)) {
            reportDefect(CacheCodes.CACHE_ARTIFACT_CHANGED, key.describe() + " entry=" + entryName
                    + " actual=" + artifactSha256Now + " consequence=不写入");
            return;
        }
        Path entry = entryFile(key, entryName);
        try {
            writeAtomically(entry, encode(key, entryName, payload));
        } catch (IOException failed) {
            reportDefect(CacheCodes.CACHE_WRITE_FAILED,
                    "entry=" + entry + " detail=" + failed + " consequence=本次不缓存，加载继续");
        }
    }

    /**
     * 清理：删过期记录与坏记录，留有效记录，最后印一行 {@code CACHE_SWEEP cleaned=N kept=M}。
     *
     * <p>删除失败的文件计入 {@code kept}（它还留在盘上），并单独记一行码——「说要删、其实没删掉」
     * 不能因为计数好看而消失。
     */
    public Sweep sweep() {
        if (!Files.isDirectory(root)) {
            System.out.println(CacheCodes.CACHE_SWEEP + " expired=0 corrupt=0 orphan=0 kept=0 root=" + root
                    + " detail=缓存目录不存在（首次启动的正常形态）");
            return new Sweep(0, 0, 0, 0);
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root, 3)) {
            walk.filter(path -> path.getFileName() != null
                            && path.getFileName().toString().endsWith(ENTRY_SUFFIX))
                    .forEach(files::add);
        } catch (IOException unreadable) {
            reportDefect(CacheCodes.CACHE_SWEEP_UNREADABLE,
                    "root=" + root + " detail=" + unreadable + " consequence=本次不清理");
        }
        files.sort(Comparator.comparing(Path::toString));
        long now = clockSeconds.getAsLong();
        int orphan = dropStaleTemporaries(now);
        int expired = 0;
        int corrupt = 0;
        int kept = 0;
        for (Path file : files) {
            Inspection inspection = inspect(file, now);
            switch (inspection.outcome()) {
                case VALID -> kept++;
                case EXPIRED -> {
                    if (delete(file, () -> "reason=" + inspection.code() + " " + inspection.detail())) {
                        expired++;
                    } else {
                        kept++;
                    }
                }
                case CORRUPT -> {
                    if (delete(file, () -> "reason=" + inspection.code() + " " + inspection.detail())) {
                        corrupt++;
                    } else {
                        kept++;
                    }
                }
            }
        }
        System.out.println(CacheCodes.CACHE_SWEEP + " expired=" + expired + " corrupt=" + corrupt
                + " orphan=" + orphan + " kept=" + kept + " root=" + root);
        return new Sweep(expired, corrupt, orphan, kept);
    }

    /** 本次进程的缓存计数，由装配点并进启动摘要的一行。 */
    public String statsLine() {
        return "cache hits=" + hits.get() + " misses=" + misses.get() + " corrupt=" + corrupt.get()
                + " entries-root=" + root;
    }

    // ─────────────────────────────── 条目编码 ───────────────────────────────

    /**
     * 一条记录的落盘形态：
     *
     * <pre>
     * unimute-load-cache/1
     * &lt;artifactSha256&gt;
     * &lt;converterVersion&gt;
     * &lt;mappingVersion&gt;
     * &lt;entryName，base64url&gt;
     * &lt;payloadSha256&gt;
     * &lt;createdEpochSecond&gt;
     *
     * &lt;payload 原始字节&gt;
     * </pre>
     *
     * <p>键的版本分量原样写入：它们由 {@link CacheKey} 校验过（无控制字符），而落盘前先校验、后写入，
     * 读取端就能把「文件被改过」与「读到旧格式」分开判。
     */
    private byte[] encode(CacheKey key, String entryName, byte[] payload) {
        String header = String.join("\n",
                MAGIC,
                key.artifactSha256(),
                key.converterVersion(),
                key.mappingVersion(),
                Base64.getUrlEncoder().withoutPadding().encodeToString(entryName.getBytes(StandardCharsets.UTF_8)),
                CacheKey.sha256Hex(payload),
                Long.toString(clockSeconds.getAsLong()));
        byte[] headerBytes = (header + "\n\n").getBytes(StandardCharsets.UTF_8);
        byte[] encoded = new byte[headerBytes.length + payload.length];
        System.arraycopy(headerBytes, 0, encoded, 0, headerBytes.length);
        System.arraycopy(payload, 0, encoded, headerBytes.length, payload.length);
        return encoded;
    }

    /** 一条读出来的记录。 */
    private record ParsedEntry(CacheKey key, String entryName, long createdEpochSecond, byte[] payload) {

        boolean matches(CacheKey requested, String requestedEntryName) {
            return key.equals(requested) && entryName.equals(requestedEntryName);
        }
    }

    private sealed interface Read {
        record Ok(ParsedEntry entry) implements Read {}

        record Bad(String code, String detail) implements Read {}
    }

    private Read read(Path file) {
        byte[] raw;
        try {
            raw = Files.readAllBytes(file);
        } catch (IOException unreadable) {
            return failWith(file, CacheCodes.CACHE_ENTRY_UNREADABLE, "读取失败 " + unreadable);
        }
        int separator = headerEnd(raw);
        if (separator < 0) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "找不到 header 与载荷之间的空行");
        }
        String[] lines = new String(raw, 0, separator, StandardCharsets.UTF_8).split("\n", -1);
        if (lines.length != 7) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "header 行数 " + lines.length + "（应为 7）");
        }
        if (!MAGIC.equals(lines[0])) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "magic 是「" + lines[0] + "」");
        }
        if (!lines[1].matches("[0-9a-f]{64}")) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "artifact 字段不是 sha256：" + lines[1]);
        }
        if (!lines[2].matches("[\\x20-\\x7e]{1,512}") || !lines[3].matches("[\\x20-\\x7e]{1,512}")) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT,
                    "版本字段不是可打印单行串（空、含控制字符或超长）");
        }
        if (!lines[4].matches("[A-Za-z0-9_-]*") || lines[4].length() % 4 == 1) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "entry 字段不是 base64url：" + lines[4]);
        }
        String entryName = new String(Base64.getUrlDecoder().decode(lines[4]), StandardCharsets.UTF_8);
        if (!lines[5].matches("[0-9a-f]{64}")) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "payload 哈希字段不是 sha256：" + lines[5]);
        }
        if (!lines[6].matches("\\d{1,18}")) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "created 字段不是秒级时间：" + lines[6]);
        }
        byte[] payload = java.util.Arrays.copyOfRange(raw, separator + 2, raw.length);
        if (!CacheKey.sha256Hex(payload).equals(lines[5])) {
            return failWith(file, CacheCodes.CACHE_ENTRY_CORRUPT, "载荷 sha256 与记录里的不一致");
        }
        CacheKey key = new CacheKey(lines[1], lines[2], lines[3]);
        return new Read.Ok(new ParsedEntry(key, entryName, Long.parseLong(lines[6]), payload));
    }

    /**
     * 清掉被中断的写入留下的临时文件（{@code entry-*.tmp}）。
     *
     * <p>只看年龄（超过 1 小时）；正在写的那一份是刚建的，不会被误删。这里用 mtime 只是判断「谁是我的垃圾」，
     * 不参与任何缓存寻址——缓存键仍然只由内容决定。
     */
    private int dropStaleTemporaries(long now) {
        List<Path> temporaries = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root, 3)) {
            walk.filter(path -> path.getFileName() != null
                            && path.getFileName().toString().startsWith("entry-")
                            && path.getFileName().toString().endsWith(".tmp"))
                    .forEach(temporaries::add);
        } catch (IOException unreadable) {
            reportDefect(CacheCodes.CACHE_SWEEP_UNREADABLE,
                    "root=" + root + " detail=" + unreadable + " consequence=本次不清理临时文件");
        }
        int dropped = 0;
        for (Path temporary : temporaries) {
            long ageSeconds;
            try {
                ageSeconds = now - Files.getLastModifiedTime(temporary).toInstant().getEpochSecond();
            } catch (IOException unreadable) {
                reportDefect(CacheCodes.CACHE_SWEEP_UNREADABLE,
                        "path=" + temporary + " detail=" + unreadable + " consequence=无法判断年龄，保留");
                continue;
            }
            if (ageSeconds > TEMP_FILE_TTL_SECONDS
                    && delete(temporary, () -> "reason=stale-temporary")) {
                dropped++;
            }
        }
        return dropped;
    }

    /** 一条记录读不回来时的唯一出口：印一行带码的诊断，再把失败值交回去（调用方不再重复记）。 */
    private static Read failWith(Path file, String code, String detail) {
        reportDefect(code, "entry=" + file + " " + detail);
        return new Read.Bad(code, detail);
    }

    private enum Outcome { VALID, EXPIRED, CORRUPT }

    private record Inspection(Outcome outcome, String code, String detail) {}

    private Inspection inspect(Path file, long now) {
        Read read = read(file);
        if (read instanceof Read.Bad bad) {
            return new Inspection(Outcome.CORRUPT, bad.code(), "entry=" + file + " " + bad.detail());
        }
        ParsedEntry entry = ((Read.Ok) read).entry();
        long age = now - entry.createdEpochSecond;
        if (age > ttlSeconds) {
            return new Inspection(Outcome.EXPIRED, CacheCodes.CACHE_ENTRY_EXPIRED,
                    "entry=" + file + " created=" + entry.createdEpochSecond + " ageSeconds=" + age
                            + " ttlDays=" + ttlDays());
        }
        return new Inspection(Outcome.VALID, "", "");
    }

    // ─────────────────────────────── 落盘 ───────────────────────────────

    private Path entryFile(CacheKey key, String entryName) {
        String namespace = key.directoryName();
        String entryDigest = CacheKey.sha256Hex(
                ("entry/" + CacheKey.FORMAT + "\n" + entryName).getBytes(StandardCharsets.UTF_8));
        return root.resolve(namespace.substring(0, 2)).resolve(namespace).resolve(entryDigest + ENTRY_SUFFIX);
    }

    private void writeAtomically(Path target, byte[] content) throws IOException {
        Path directory = target.getParent();
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, "entry-", ".tmp");
        try {
            Files.write(temp, content);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                reportDefect(CacheCodes.CACHE_MOVE_FALLBACK,
                        "path=" + target + " detail=" + unsupported.getMessage());
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException failed) {
            cleanupTemp(temp);
            throw failed;
        }
    }

    private static void cleanupTemp(Path temp) {
        try {
            Files.deleteIfExists(temp);
        } catch (IOException failed) {
            reportDefect(CacheCodes.CACHE_DELETE_FAILED,
                    "path=" + temp + " detail=" + failed + " consequence=残留临时文件");
        }
    }

    /**
     * 删一条记录，返回是否真的删掉了。
     *
     * <p>成功时**不**在这里印行：过期条目的删除靠 {@code CACHE_SWEEP cleaned=…} 那一行计数，
     * 坏条目的删除由读失败处已带的码说明；只有「说要删、没删掉」才在这里单独记一行。
     */
    private static boolean delete(Path file, java.util.function.Supplier<String> why) {
        try {
            Files.deleteIfExists(file);
            return true;
        } catch (IOException failed) {
            reportDefect(CacheCodes.CACHE_DELETE_FAILED,
                    "entry=" + file + " detail=" + failed + " " + why.get() + " action=still-present");
            return false;
        }
    }

    // ─────────────────────────────── 杂项 ───────────────────────────────

    /** TTL 配置读法：缺省用默认值；有值但读不懂（非整数、越界）也用默认值，并记一行码。 */
    private static int ttlDays(String raw, Path config) {
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return DEFAULT_TTL_DAYS;
        }
        if (!trimmed.matches("\\d{1,5}")) {
            reportDefect(CacheCodes.CACHE_CONFIG_INVALID, "file=" + config + " key=" + CONFIG_TTL_DAYS
                    + " value=「" + raw + "」 fallbackDays=" + DEFAULT_TTL_DAYS);
            return DEFAULT_TTL_DAYS;
        }
        int days = Integer.parseInt(trimmed);
        if (days > 3650) {
            reportDefect(CacheCodes.CACHE_CONFIG_INVALID, "file=" + config + " key=" + CONFIG_TTL_DAYS
                    + " value=" + days + " 超过 3650 天上限 fallbackDays=" + DEFAULT_TTL_DAYS);
            return DEFAULT_TTL_DAYS;
        }
        return days;
    }

    /** 唯一的失败汇：一段带码的缓存诊断行（停用缓存也要走它，让「没在加速」有据可查）。 */
    public static void reportDefect(String code, String detail) {
        System.out.println("cache " + code + " " + detail);
    }

    private static long epochSeconds() {
        return System.currentTimeMillis() / 1000L;
    }

    private static int headerEnd(byte[] raw) {
        for (int index = 0; index + 1 < raw.length; index++) {
            if (raw[index] == '\n' && raw[index + 1] == '\n') {
                return index;
            }
        }
        return -1;
    }

    private static String sha256OfFile(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException absent) {
            throw new IllegalStateException("运行环境没有 SHA-256：无法给加载缓存做内容寻址", absent);
        }
        byte[] buffer = new byte[8192];
        try (InputStream input = Files.newInputStream(file)) {
            int read = input.read(buffer);
            while (read >= 0) {
                digest.update(buffer, 0, read);
                read = input.read(buffer);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
