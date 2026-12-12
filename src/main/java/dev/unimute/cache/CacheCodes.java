package dev.unimute.cache;

/**
 * 加载缓存自己的诊断码。
 *
 * <p>分成两类、<b>不许合并</b>：
 *
 * <ul>
 *   <li><b>「查不到」</b>（{@link #CACHE_ENTRY_ABSENT}、{@link #CACHE_ARTIFACT_CHANGED}）：正常的未命中，
 *       缓存没有这一条，或者制品内容已经不是键里那份。未命中不是错误，按未命中处理；</li>
 *   <li><b>「读坏了」</b>（{@link #CACHE_ENTRY_CORRUPT}、{@link #CACHE_ENTRY_KEY_MISMATCH}、
 *       {@link #CACHE_ENTRY_EXPIRED}）：这条记录是我们自己写下的，却读不回来 / 对不上号 / 已经过期。
 *       处置是<b>删该条 + 带码记一行</b>，然后按未命中继续——不静默跳过。</li>
 * </ul>
 *
 * <p>为什么不能混成一种：混起来之后，「缓存里没有这一条」（正常、缓存本来就是可选加速）与
 * 「缓存里有一条垃圾」（我们的写入/解析出错）在报表上是同一个数，后者就永远没人看。
 *
 * <p>归属说明：这些码今天只在本包内产出与消费，尚未登记进 {@code failure/HostCodes}（那是契约层的表，
 * 不属于本线程的路径）。登记之前它们只出现在缓存自己的日志行里，不会进拒绝码统计。
 */
public final class CacheCodes {

    /** 命中：载荷完整且验过哈希。不记逐条日志（一次启动成千上万次命中），计数进 {@code cache hits=…}。 */
    public static final String CACHE_HIT = "CACHE_HIT";

    /** 未命中：缓存里没有这一条。正常形态，按未命中继续，不删任何东西。 */
    public static final String CACHE_ENTRY_ABSENT = "CACHE_ENTRY_ABSENT";

    /** 记录读不回来（截断、magic 不符、字段缺失、载荷哈希对不上）：删该条 + 记这一行。 */
    public static final String CACHE_ENTRY_CORRUPT = "CACHE_ENTRY_CORRUPT";

    /** 记录读不出来（文件打不开 / 被占用）：删该条 + 记这一行；与「内容坏了」分开。 */
    public static final String CACHE_ENTRY_UNREADABLE = "CACHE_ENTRY_UNREADABLE";

    /** 记录里的键分量与本次请求的键不一致：删该条 + 记这一行（按内容寻址不该出现，出现就是路径用错）。 */
    public static final String CACHE_ENTRY_KEY_MISMATCH = "CACHE_ENTRY_KEY_MISMATCH";

    /** 记录超过 TTL：删该条 + 记这一行。 */
    public static final String CACHE_ENTRY_EXPIRED = "CACHE_ENTRY_EXPIRED";

    /** 制品的实际内容与键里的 sha256 不一致：当未命中，不读记录也不写记录。 */
    public static final String CACHE_ARTIFACT_CHANGED = "CACHE_ARTIFACT_CHANGED";

    /** 制品文件读不出来：当未命中（「查不到」）并记一行，不把它当成「记录坏了」。 */
    public static final String CACHE_ARTIFACT_UNREADABLE = "CACHE_ARTIFACT_UNREADABLE";

    /** 写记录失败：记一行，本次不缓存（加载本身不受影响）。 */
    public static final String CACHE_WRITE_FAILED = "CACHE_WRITE_FAILED";

    /** 平台不支持原子替换：退回普通替换并记一行（不是错误，但必须看得见）。 */
    public static final String CACHE_MOVE_FALLBACK = "CACHE_MOVE_FALLBACK";

    /** 删坏记录失败：记一行，文件留在盘上（不静默）。 */
    public static final String CACHE_DELETE_FAILED = "CACHE_DELETE_FAILED";

    /** TTL 配置的值读不懂：用默认 30 天并记一行。 */
    public static final String CACHE_CONFIG_INVALID = "CACHE_CONFIG_INVALID";

    /** TTL 配置读不出来：用默认 30 天并记一行。 */
    public static final String CACHE_CONFIG_UNREADABLE = "CACHE_CONFIG_UNREADABLE";

    /** 清理无法遍历缓存目录：记一行，本次不清理。 */
    public static final String CACHE_SWEEP_UNREADABLE = "CACHE_SWEEP_UNREADABLE";

    /** 根目录来自覆盖键：装配点不自动清理，记一行说明「本次没清」。 */
    public static final String CACHE_SWEEP_DEFERRED = "CACHE_SWEEP_DEFERRED";

    /** 清理结果：一行，总数与分栏并列：{@code cleaned= kept= expired= corrupt= orphan=}。 */
    public static final String CACHE_SWEEP = "CACHE_SWEEP";

    /** 缓存被整体停用（键的必要分量算不出来）。停用是显式事实，不是静默降级。 */
    public static final String CACHE_DISABLED = "CACHE_DISABLED";

    private CacheCodes() {}
}
