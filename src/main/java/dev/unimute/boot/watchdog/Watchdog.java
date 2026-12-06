package dev.unimute.boot.watchdog;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

/**
 * 启动期看门狗：**卡死的时候必须留下证据**，而不是让玩家看到「点了启动，什么都没发生」。
 *
 * <p>事故背景：宿主 + 客户端 + 模组 + 映射压在一台 16 GB 的机器上时，进程会卡死在某个阶段，
 * 而那时我们既没有堆栈、也不知道卡在哪一段、更不知道刚加载到哪个模组——因为 print 是在卡住<b>之后</b>才需要的，
 * 而卡住的那条线程已经没有机会再打一行。所以证据必须由<b>另一条线程</b>在<b>另一个文件</b>里持续写下来。
 *
 * <p><b>四条硬约束</b>（都是踩过的坑推出来的）：
 * <ol>
 *   <li><b>独立线程</b>：它不能挂在被模组代码卡住的那条路径上，否则它和主线程一起卡；</li>
 *   <li><b>不碰模组类、不触发类加载</b>：看门狗只要读到一个需要加载的类名就可能把加载链搅进循环
 *       （{@code ClassCircularityError} 那次事故的形状），所以它只写字符串、只读系统属性。
 *       需要宿主侧的信息时走 {@link #note(String, String)} 的<b>快照</b>，不在这里回调任何人；</li>
 *   <li><b>心跳写独立文件</b>：{@code <gameDir>/unimute-watchdog.log}，逐行 flush——进程被硬杀时最后一行就是最后证据；</li>
 *   <li><b>转储要么写完整，要么明说没写成</b>：先 flush+close 再退出，绝不「写一半就退出」。</li>
 * </ol>
 *
 * <h2>阶段 id 的两套前缀，不许混</h2>
 *
 * <p>{@code boot:} 是启动侧自己排的阶段（参数 → 接缝 → 主循环 → atlas/window 这类）；
 * {@code mod:} 是**模组初始化期**按字节码顺序摸到的上游类分出来的 13 段，顺序见主导者的
 * {@code handoffs/api-surface/stages-forge.md}：
 * {@code mod-ctor → side-dist → config → eventbus → registry → items → fluids → capabilities →
 * network → client → util → fml-misc → misc}。
 *
 * <p>两套的意义不同：{@code boot:} 回答「我们的加载器走到哪一步」，{@code mod:} 回答「某个模组初始化时卡在哪一族上游类上」。
 * 混成一个名字空间会让下一次卡死更难查——那正是这个类要消灭的东西。{@code stage=} 的值因此一律带前缀，
 * 人话放 {@code detail=}。
 *
 * <h2>超时按段算，不给整个启动一个总超时</h2>
 *
 * <p>每一段的上限 = {@code max(minStageSec, 该类数 × perClassMs)}，并且**写进心跳行**（{@code budget_s=}）。
 * 只给总超时的话，日志只能说「启动超时」，说不出「卡在 mod:items」——那等于看门狗没解决它本来要解决的问题。
 *
 * <p>最该盯的三段是 {@code mod:items} / {@code mod:network} / {@code mod:fml-misc}：我们在这三族的覆盖几乎为零
 * （1/4、0/3、0/3），是最可能卡住的地方；而 {@code mod:mod-ctor}（5/5）与 {@code mod:side-dist}（2/2）已齐，
 * **卡在那两段说明是接线错，不是缺类**——这个区分本身就值钱。
 *
 * <h2>三条刹车</h2>
 * <ul>
 *   <li>阶段超预算 → 转储（带当前 {@code stage=}），**不退出**：慢但正常的机器不该被杀；</li>
 *   <li>内存：堆占用连续 {@value #DEFAULT_HEAP_HOLD_SECONDS} 秒高于 {@value #DEFAULT_HEAP_PERCENT}% → 转储后主动退出。
 *       主动退出是可诊断的，让操作系统 swap 到整机卡死不是；</li>
 *   <li>硬上限：从启动算起超过 {@value #DEFAULT_DEADLINE_SECONDS} 秒 → 转储后主动退出（兜底，不是主判据）。</li>
 * </ul>
 *
 * <p>两条退出都走 {@link #EXIT_WATCHDOG}，**不与 {@code EXIT_REFUSED=1} / 崩溃 3 撞**。
 * 主循环一开始（{@link #STAGE_MAIN_LOOP}）看门狗即收工：它守的是启动期，不是整场游戏。
 *
 * <p>可调属性：{@code unimute.watchdog.off}、{@code .minStageSec}、{@code .perClassMs}、{@code .deadlineSec}、
 * {@code .heapPercent}、{@code .heapHoldSec}。
 *
 * <h2>改动须知：这份清单是跨层契约，不是本类的私有细节</h2>
 *
 * <p>宿主侧（`host/**`，L5 的路径）用**反射**读 {@link #STAGE_ORDER} 与 {@link #NOTE_REGISTRY_ACTIVE} /
 * {@link #NOTE_MODS_CONSTRUCTED} 来发心跳与状态位——它不 import 本类，因为那会让它的分支在没有本批文件时编不过。
 * 因此下面三条是契约，改之前要想清楚：
 *
 * <ol>
 *   <li>{@link #STAGE_ORDER} **必须是 `public static final List<String>`**，元素顺序就是启动顺序，下标一期一会；
 *       改成 private、改成别的类型、或者删掉它，宿主侧会打一行 `读不到看门狗的 STAGE_ORDER` 然后
 *       **停止发送所有心跳**——不静默、也不崩启动，但**看门狗会变成聋子**，卡死时又只剩空白；</li>
 *   <li>每个阶段 id 都是一个 `public static final String STAGE_*` 常量，**宿主侧按字段名取，不自己拼字符串**。
 *       增删常量可以，改名要在同一批里通知 L5——同一个 id 出现两份字面量，就是我们那条「一份判断一个实现」的反面；</li>
 *   <li>两个状态位键名（{@code registry.active} / {@code mods.constructed}）同理：它们出现在转储的固定两格，
 *       改名会让旧转储与新代码对不上。</li>
 * </ol>
 */
public final class Watchdog {

    /** 看门狗主动退出用的退出码。单列一个数：{@code 1} 是拒绝、{@code 3} 是崩溃，都不能共用。 */
    public static final int EXIT_WATCHDOG = 90;

    /** 心跳文件（相对游戏目录）。玩家卡死后第一个要看的就是它。 */
    public static final String LOG_FILE_NAME = "unimute-watchdog.log";

    /** 转储文件前缀（相对游戏目录）。 */
    public static final String DUMP_FILE_PREFIX = "unimute-watchdog-dump-";

    /**
     * 全部阶段 id 的**唯一清单**：常量 + 下面的 {@link #STAGE_ORDER} 由同一批字面量拼出来。
     *
     * <p>为什么每个 id 都要是一个常量：宿主侧（`host/**`，不是本层的路径）要用反射调本类，
     * 它多写一份手写字符串，两边就差一个字符——而差一个字符只会得到 `WATCHDOG_STAGE_UNKNOWN`，
     * 那条告警在真机输出里会被淹没。**一个 id 两份字面量，就是「一份判断两份实现」的反面教材。**
     * 宿主侧应当读 {@link #STAGE_ORDER}（或按字段名取常量），不要自己拼字符串。
     */
    public static final String STAGE_ARGUMENTS = "boot:args";

    public static final String STAGE_HOST_LOADER = "boot:host-loader";

    public static final String STAGE_CLIENT_JAR = "boot:client-jar";

    public static final String STAGE_MODS_SCAN = "boot:mods-scan";

    public static final String STAGE_REGISTRY_ACTIVE = "boot:registry-active";

    public static final String STAGE_MAIN_LOOP = "boot:main-loop";

    public static final String STAGE_MOD_CTOR = "mod:mod-ctor";

    public static final String STAGE_MOD_SIDE_DIST = "mod:side-dist";

    public static final String STAGE_MOD_CONFIG = "mod:config";

    public static final String STAGE_MOD_EVENTBUS = "mod:eventbus";

    public static final String STAGE_MOD_REGISTRY = "mod:registry";

    public static final String STAGE_MOD_ITEMS = "mod:items";

    public static final String STAGE_MOD_FLUIDS = "mod:fluids";

    public static final String STAGE_MOD_CAPABILITIES = "mod:capabilities";

    public static final String STAGE_MOD_NETWORK = "mod:network";

    public static final String STAGE_MOD_CLIENT = "mod:client";

    public static final String STAGE_MOD_UTIL = "mod:util";

    public static final String STAGE_MOD_FML_MISC = "mod:fml-misc";

    public static final String STAGE_MOD_MISC = "mod:misc";

    /**
     * 转储里的两个关键状态位：**它们回答的是「责任在谁」**，所以必须固定存在、缺席也要显式写出来。
     *
     * <p>{@code registry.active} 的含义是**我们这个实现自己的判据**：注册表的**查询面**（{@code getValue}/{@code getKey}）
     * 从哪一刻起答得出真值。注意它**不是**「不激活模组就会 NPE」——我们的 {@code ForgeRegistries.ITEMS}/{@code BLOCKS}
     * 是自报名句柄，构造期读到的是句柄而不是 null（L5 核过），上游 Forge 那条「静态初始化即查注册表」的行为在这里不成立。
     * 所以这一格回答的是「卡住的时候注册表能不能查」，而不是「谁会因此崩」。
     *
     * <p>{@code mods.constructed} 是 {@code N/M}：卡死时能说出「已经构造完几个、卡在第几个」。
     * 两格都由宿主侧在推进时用 {@link #note(String, String)} 登记；**看门狗不回调任何人**。
     */
    public static final String NOTE_REGISTRY_ACTIVE = "registry.active";

    public static final String NOTE_MODS_CONSTRUCTED = "mods.constructed";

    /**
     * 启动链的完整阶段顺序，**唯一清单**；宿主侧要发阶段就从这里取（按下标或按字段名取常量），不要手写字符串。
     *
     * <p>顺序下标（稳定，改动要同步告诉 L5）：0 args / 1 host-loader / 2 client-jar / 3 mods-scan /
     * 4 registry-active / 5 mod-ctor / 6 side-dist / 7 config / 8 eventbus / 9 registry / 10 items /
     * 11 fluids / 12 capabilities / 13 network / 14 client / 15 util / 16 fml-misc / 17 misc / 18 main-loop。
     *
     * <p>{@code boot:registry-active} 排在 {@code mod:mod-ctor} 之前：它标记的是「注册表的查询面从此答得出真值」。
     * 卡在这一格与卡在 {@code mod:mod-ctor} 的责任人不同——前者是我们的激活还没做完，后者是模组自己的构造，
     * 而两段在只有「启动超时」的日志里长得一模一样。
     */
    public static final List<String> STAGE_ORDER = List.of(
            STAGE_ARGUMENTS,
            STAGE_HOST_LOADER,
            STAGE_CLIENT_JAR,
            STAGE_MODS_SCAN,
            STAGE_REGISTRY_ACTIVE,
            STAGE_MOD_CTOR,
            STAGE_MOD_SIDE_DIST,
            STAGE_MOD_CONFIG,
            STAGE_MOD_EVENTBUS,
            STAGE_MOD_REGISTRY,
            STAGE_MOD_ITEMS,
            STAGE_MOD_FLUIDS,
            STAGE_MOD_CAPABILITIES,
            STAGE_MOD_NETWORK,
            STAGE_MOD_CLIENT,
            STAGE_MOD_UTIL,
            STAGE_MOD_FML_MISC,
            STAGE_MOD_MISC,
            STAGE_MAIN_LOOP);

    public static final String OFF_PROPERTY = "unimute.watchdog.off";
    public static final String MIN_STAGE_SECONDS_PROPERTY = "unimute.watchdog.minStageSec";
    public static final String PER_CLASS_MILLIS_PROPERTY = "unimute.watchdog.perClassMs";
    public static final String DEADLINE_SECONDS_PROPERTY = "unimute.watchdog.deadlineSec";
    public static final String HEAP_PERCENT_PROPERTY = "unimute.watchdog.heapPercent";
    public static final String HEAP_HOLD_SECONDS_PROPERTY = "unimute.watchdog.heapHoldSec";

    /**
     * 逐段预算覆盖的属性前缀：{@code -Dunimute.watchdog.stageBudget.modCtor=180}（键由 {@link #stageBudgetKey} 拼出）。
     *
     * <p><b>名字为什么不用 {@code STAGE_} 开头</b>：宿主侧（{@code host/**}）的阶段表自证把
     * 「所有 {@code public static final String STAGE_*} 常量」当成阶段 id 逐条核对。这条属性前缀也是个常量，
     * 一叫 {@code STAGE_BUDGET_PROPERTY_PREFIX} 就会被当成一个阶段 id 去核，真机 r29 上直接产出
     * {@code WATCHDOG_STAGE_ORDER_DIFF constant=STAGE_BUDGET_PROPERTY_PREFIX id=unimute.watchdog.stageBudget. 不在 STAGE_ORDER 里}。
     * 名字前缀是那道自检的判据，所以修法是把名字改对，不是给自检加排除名单。
     */
    public static final String BUDGET_PROPERTY_PREFIX = "unimute.watchdog.stageBudget.";

    /**
     * 健康监控（宿主侧 {@code dev.unimute.host.HealthMonitor}）接上来的四个读口。
     *
     * <p><b>为什么要外部注入</b>：判「这一段是慢还是死」需要加载分支自己的进度，而那个事实只有宿主侧有。
     * 看门狗自己只能看见「日志多久没动」——r28 真机里正是这条判据把「在解包的模组」判成了「卡死」。
     * 所以判据搬到宿主侧（加载分支报进度、监控分支报状态），本类只执行结论。{@code boot/**} 不反向依赖
     * {@code host/**}，四个读口因此是 JDK 的函数接口，由宿主侧反射注入。
     *
     * <p>没有注入、或监控自己挂了（{@code degraded} 为真）时退回旧口径（只看日志沉默）并**明说**一行：
     * 不许静默变成「没人看」。
     */
    public static void attachHealth(java.util.function.BooleanSupplier blocked,
            java.util.function.LongSupplier blockedForMillis, java.util.function.Supplier<String> reason,
            java.util.function.BooleanSupplier degraded) {
        health = new Feed(blocked, blockedForMillis, reason, degraded);
        // 静态上下文里没有心跳写入器（它是实例的）：这一行直接进 stderr，说明判据来源已经换人。
        System.err.println("WATCHDOG_HEALTH_ATTACHED budget_source=health（blockedFor 判据取代「日志沉默」）");
    }

    /**
     * 健康读口。**没有「未接线」这个状态**：未接线时是一个「永远不卡住、永远算不出来」的常量实现。
     *
     * <p>为什么不是一组可空字段：可空就要在每个读点写 null 守卫，而「读不到就返回兜底值」正是本项目
     * 禁止的静默降级形态（SC003/SC006 抓的就是它）。这里让缺席本身成为一个诚实的实现——
     * {@code degraded=true} 表示「判死活这件事没人看着」，看门狗据此退回旧口径并明说。
     */
    private record Feed(java.util.function.BooleanSupplier blocked,
            java.util.function.LongSupplier blockedForMillis,
            java.util.function.Supplier<String> reason,
            java.util.function.BooleanSupplier degraded) {

        /** 未接线：不报卡住、没算过时长、原因是 not-attached、且自报 degraded（让看门狗走旧口径并留痕）。 */
        static final Feed ABSENT = new Feed(() -> false, () -> 0L, () -> "not-attached", () -> true);
    }

    private static volatile Feed health = Feed.ABSENT;

    /** 任何一段的最小预算：再短的段也可能要建类、读配置。 */
    static final int DEFAULT_MIN_STAGE_SECONDS = 20;

    /** 单个上游类给多少毫秒：段预算 = 该类数 × 这个值，与最小预算取大。 */
    static final int DEFAULT_PER_CLASS_MILLIS = 3000;

    /**
     * {@code mod:mod-ctor} 的缺省预算：模组构造里有解包、读配置、建资源包，二十秒落在「正常模组」那一边。
     *
     * <p>其余段仍按 {@code max(minStageSec, 类数 × perClassMs)} 算——只有这一段单独抬，因为它是唯一
     * 「模组自己的代码在跑」的段：工作量由制品内容决定，按类数估不出来。
     */
    static final int DEFAULT_MOD_CTOR_STAGE_SECONDS = 180;

    static final int DEFAULT_DEADLINE_SECONDS = 900;
    static final int DEFAULT_HEAP_PERCENT = 85;
    static final int DEFAULT_HEAP_HOLD_SECONDS = 10;

    /** 转储里每线程最多写多少帧：够看出卡在哪，又不会把转储本身撑成一兆。 */
    private static final int FRAMES_PER_THREAD = 120;

    /** 转储里附带的日志尾巴行数。 */
    private static final int LOG_TAIL_LINES = 100;

    private static final AtomicBoolean STARTED = new AtomicBoolean();

    /** 未启动时是一个空实现：所有写操作落到 /dev/null，因此调用点不需要判空（判空就是静默跳过）。 */
    private static volatile Watchdog active = disabled();

    private final Path gameDirectory;
    private final int minStageSeconds;
    private final int perClassMillis;
    private final int deadlineSeconds;
    private final int heapPercent;
    private final int heapHoldSeconds;
    private final long startedAtMillis = System.currentTimeMillis();
    private final AtomicBoolean done = new AtomicBoolean();
    private final Map<String, String> notes = new ConcurrentHashMap<>();

    private volatile String stage = "未开始";
    private volatile String stageDetail = "";
    private volatile long stageSinceMillis = System.currentTimeMillis();
    private volatile long stageBudgetMillis = DEFAULT_MIN_STAGE_SECONDS * 1000L;
    private volatile boolean stageBudgetDumped;
    private boolean healthDegradedAnnounced;
    private volatile int stageIndex = -1;
    private volatile Writer heartbeat;

    private Watchdog(Path gameDirectory, int minStageSeconds, int perClassMillis, int deadlineSeconds, int heapPercent,
            int heapHoldSeconds) {
        this.gameDirectory = gameDirectory;
        this.minStageSeconds = minStageSeconds;
        this.perClassMillis = perClassMillis;
        this.deadlineSeconds = deadlineSeconds;
        this.heapPercent = heapPercent;
        this.heapHoldSeconds = heapHoldSeconds;
    }

    /**
     * 启动看门狗（幂等）。在游戏目录已知之后、任何可能卡住的动作之前调用。
     *
     * <p>关闭开关是给「我明确不要它」留的口子（{@code -Dunimute.watchdog.off=1}）；关掉时连心跳文件都不建。
     */
    public static void start(Path gameDirectory) {
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        Watchdog watchdog = new Watchdog(gameDirectory,
                intProperty(MIN_STAGE_SECONDS_PROPERTY, DEFAULT_MIN_STAGE_SECONDS),
                intProperty(PER_CLASS_MILLIS_PROPERTY, DEFAULT_PER_CLASS_MILLIS),
                intProperty(DEADLINE_SECONDS_PROPERTY, DEFAULT_DEADLINE_SECONDS),
                intProperty(HEAP_PERCENT_PROPERTY, DEFAULT_HEAP_PERCENT),
                intProperty(HEAP_HOLD_SECONDS_PROPERTY, DEFAULT_HEAP_HOLD_SECONDS));
        active = watchdog;
        watchdog.beginThread();
    }

    /**
     * 记一个阶段（心跳一行）。
     *
     * <p>段预算 = {@code max(minStageSec, classCount × perClassMs)}。{@code classCount} 是**这一段要过的上游类数**
     * （{@code mod:*} 段用主导者那份阶段表的数字，{@code boot:*} 段不知道就传 0 = 按最小预算）。
     *
     * <p>为什么必须按段算：只给整个启动一个总超时的话，日志只能说「启动超时」，说不出「卡在 mod:items」——
     * 那等于这个类没解决它本来要解决的问题。大段和小段共用一个预算也一样：要么误报大段，要么漏报小段。
     */
    public static void stage(String stage, String detail, int classCount) {
        active.markStage(stage, detail, classCount);
    }

    /** 记一个宿主侧的快照，卡死转储里原样打出来。**只收字符串**：这里不许回调任何人。 */
    public static void note(String key, String value) {
        active.markNote(key, value);
    }

    /** 主循环已开始：看门狗收工（它守的是启动期）。 */
    public static void complete() {
        active.markDone();
    }

    /**
     * <b>已经给出判决</b>：看门狗收工，之后的等待一律不算「卡住」。
     *
     * <p>为什么要单独一条而不是复用 {@link #complete()}：判决之后的时间是花在<b>人</b>身上的
     * （失败窗口摆着等玩家读完再关），不是启动在推进。实测那一轮：拒绝已经打印、失败页已经上屏，
     * 20 秒后看门狗照样落了一行 {@code WATCHDOG_STAGE_TIMEOUT stage=boot:args idle_s=20 budget_s=20}——
     * 读日志的人只会得出「它卡在参数阶段」，而那时结论早就有了。**把一次已判决的运行报成卡死，
     * 比不报更贵**：它会把人的注意力从真正的失败原因上引开。
     */
    public static void decided(String outcome) {
        active.markNote("decision", outcome);
        active.markDone();
    }

    private static Watchdog disabled() {
        Watchdog watchdog = new Watchdog(null, DEFAULT_MIN_STAGE_SECONDS, DEFAULT_PER_CLASS_MILLIS, 0, 100, 0);
        watchdog.heartbeat = nullWriter();
        watchdog.notes.put("watchdog", "disabled");
        return watchdog;
    }

    private static Writer nullWriter() {
        return new java.io.OutputStreamWriter(OutputStream.nullOutputStream(), StandardCharsets.UTF_8);
    }

    private void beginThread() {
        if (flag(OFF_PROPERTY)) {
            // 关掉就是关掉：连心跳文件都不许建，否则「开关有效」这件事只能靠读代码相信。
            heartbeat = nullWriter();
            System.err.println("WATCHDOG_OFF reason=" + OFF_PROPERTY + "（心跳与转储都不会产生）");
            return;
        }
        publishStageTable();
        Thread thread = new Thread(this::guard, "unimute-watchdog");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * 启动即公布阶段表：**把「读错阶段清单」从「真机卡死时才发现某个 {@code stage=} 从没出现过」变成当场看得见**。
     *
     * <p>宿主侧用反射按字段名读常量（零顺序耦合，但字段名本身是它那侧的一行字面量）。拼错不会崩，只会让某一格
     * 心跳永远缺席——而缺席和「那一段确实没跑到」在日志里长得一样。两行补齐了这个不对称：
     * 第一行给规模与首尾（够粗看，一眼扫出被截断或换名），第二行逐条 {@code 下标=id}，
     * 让「按下标取」和「按字段名取」两种读法都有可对照的原文。
     */
    private void publishStageTable() {
        announce("watchdog stages", "count=" + STAGE_ORDER.size()
                + " first=" + STAGE_ORDER.get(0) + " last=" + STAGE_ORDER.get(STAGE_ORDER.size() - 1));
        StringBuilder order = new StringBuilder();
        for (int index = 0; index < STAGE_ORDER.size(); index++) {
            if (index > 0) {
                order.append(' ');
            }
            order.append(index).append('=').append(STAGE_ORDER.get(index));
        }
        announce("watchdog stage-order", order.toString());
    }

    /** 健康读口是否可用：接上了、且监控自己没挂。不可用时退回「日志沉默」旧口径（只报不杀）。 */
    private static boolean healthUsable() {
        return !health.degraded().getAsBoolean();
    }

    /**
     * 逐段预算（毫秒）。三档，按优先级：
     *
     * <ol>
     *   <li>{@code -Dunimute.watchdog.stageBudget.<key>=<秒>}：真机上某一段确实要更久时用它抬，不改代码；</li>
     *   <li>{@code mod:mod-ctor}：{@link #DEFAULT_MOD_CTOR_STAGE_SECONDS}；</li>
     *   <li>其余：{@code max(minStageSec, 类数 × perClassMs)}。</li>
     * </ol>
     *
     * <p>预算只是**上限**：真正决定「杀不杀」的是健康监控报的 {@code blockedFor}（见 {@link #attachHealth}）。
     * 把预算当判据本身就是 r28 那次误判——二十秒墙钟到点并不等于模组死了。
     */
    static long stageBudgetMillis(String stage, int classCount, int minStageSeconds, int perClassMillis) {
        int override = intProperty(BUDGET_PROPERTY_PREFIX + stageBudgetKey(stage), 0);
        if (override > 0) {
            return override * 1000L;
        }
        long estimated = classCount > 0
                ? Math.max(minStageSeconds * 1000L, classCount * (long) perClassMillis)
                : minStageSeconds * 1000L;
        if (STAGE_MOD_CTOR.equals(stage)) {
            return Math.max(estimated, DEFAULT_MOD_CTOR_STAGE_SECONDS * 1000L);
        }
        return estimated;
    }

    /**
     * 阶段 id 到属性键：{@code mod:mod-ctor} 变成 {@code modCtor}，{@code boot:host-loader} 变成 {@code bootHostLoader}。
     *
     * <p>为什么不直接用 id 拼：属性名里带冒号和减号，命令行上要转义，抄错一次就静默退回默认值。
     */
    static String stageBudgetKey(String stage) {
        StringBuilder key = new StringBuilder(stage.length());
        boolean upper = false;
        for (int index = 0; index < stage.length(); index++) {
            char letter = stage.charAt(index);
            if (letter == ':' || letter == '-' || letter == '_') {
                upper = key.length() > 0;
                continue;
            }
            key.append(upper ? Character.toUpperCase(letter) : letter);
            upper = false;
        }
        return key.toString();
    }

    private void markStage(String next, String detail, int classCount) {
        long budget = stageBudgetMillis(next, classCount, minStageSeconds, perClassMillis);
        checkOrder(next);
        stage = next;
        stageDetail = detail;
        stageBudgetMillis = budget;
        stageSinceMillis = System.currentTimeMillis();
        stageBudgetDumped = false;
        writeLine("stage=" + next + " detail=" + detail + " budget_s=" + (budget / 1000L) + " classes=" + classCount
                + " at=" + stageSinceMillis + " since_start_ms=" + (stageSinceMillis - startedAtMillis));
    }

    /**
     * 阶段顺序校验。**这是看门狗自己消费 {@link #STAGE_ORDER} 的地方**，也是它比「一个总超时」多出来的信息：
     * 卡在 {@code boot:registry-active} 与卡在 {@code mod:mod-ctor} 责任人不同，顺序错了它们会看起来一样。
     *
     * <p>只报告，不中止：顺序异常本身不是拒绝理由，但必须留痕。
     */
    private void checkOrder(String next) {
        int index = STAGE_ORDER.indexOf(next);
        int previous = stageIndex;
        stageIndex = index;
        if (index < 0) {
            announce("watchdog stage-unknown", "stage=" + next + "（不在 STAGE_ORDER 里）");
            return;
        }
        if (previous >= 0 && index < previous) {
            announce("watchdog stage-backwards", "from=" + STAGE_ORDER.get(previous) + " to=" + next);
        }
    }

    private void markNote(String key, String value) {
        notes.put(key, value);
    }

    private void markDone() {
        if (!done.compareAndSet(false, true)) {
            return;
        }
        writeLine("watchdog done stage=" + stage + " at=" + System.currentTimeMillis()
                + " elapsed_ms=" + (System.currentTimeMillis() - startedAtMillis));
    }

    /**
     * 守护线程本体：每秒看一次，三条刹车各自决定「转储」还是「转储并退出」。
     *
     * <p>用 {@link LockSupport#parkNanos} 而不是 {@code Thread.sleep}：后者抛 {@code InterruptedException}，
     * 而这里除了「被打断就退出循环」之外没有别的处理可做——那种 catch 就是本项目明令禁止的静默吞异常。
     */
    private void guard() {
        long lastHeapHighMillis = -1L;
        while (!done.get()) {
            LockSupport.parkNanos(1_000_000_000L);
            long now = System.currentTimeMillis();
            if (done.get()) {
                return;
            }
            if (healthUsable()) {
                long blockedFor = health.blockedForMillis().getAsLong();
                if (health.blocked().getAsBoolean() && blockedFor > stageBudgetMillis && !stageBudgetDumped) {
                    stageBudgetDumped = true;
                    // 杀之前把「为什么判定它死了」的依据全部打出来：没有依据的超时行等于主观判断。
                    announce("watchdog kill", "stage=" + stage + " phase=" + stageDetail
                            + " blockedFor_s=" + (blockedFor / 1000L)
                            + " " + health.reason().get()
                            + " budget_s=" + (stageBudgetMillis / 1000L)
                            + " reason=health-blocked dump=" + dump("health-blocked"));
                    Runtime.getRuntime().halt(EXIT_WATCHDOG);
                    return;
                }
            } else {
                if (!healthDegradedAnnounced) {
                    healthDegradedAnnounced = true;
                    announce("watchdog health-degraded", "reason=" + health.reason().get()
                            + " fallback=log-silence");
                }
                long idle = now - stageSinceMillis;
                if (idle > stageBudgetMillis && !stageBudgetDumped) {
                    stageBudgetDumped = true;
                    announce("watchdog stage-timeout", "stage=" + stage + " detail=" + stageDetail
                            + " idle_s=" + (idle / 1000L) + " budget_s=" + (stageBudgetMillis / 1000L)
                            + " note=log-silence（没有健康读口时的旧口径，不据此杀进程）"
                            + " dump=" + dump("stage-timeout"));
                }
            }
            lastHeapHighMillis = heapBrake(lastHeapHighMillis, now);
            if (now - startedAtMillis > deadlineSeconds * 1000L) {
                announce("watchdog deadline", "deadline_s=" + deadlineSeconds + " stage=" + stage
                        + " dump=" + dump("deadline"));
                Runtime.getRuntime().halt(EXIT_WATCHDOG);
            }
        }
    }

    /**
     * 内存刹车：堆占用高于阈值并持续 {@code heapHoldSeconds} 秒才动手，避免把一次 GC 前的尖峰当事故。
     *
     * <p>返回「本次采样仍是高位」的起始时刻，供下一次采样判断持续时长。
     */
    private long heapBrake(long highSinceMillis, long now) {
        Runtime runtime = Runtime.getRuntime();
        long max = runtime.maxMemory();
        long used = runtime.totalMemory() - runtime.freeMemory();
        boolean high = max > 0 && used * 100L / max >= heapPercent;
        if (!high) {
            return -1L;
        }
        if (highSinceMillis < 0L) {
            return now;
        }
        if (now - highSinceMillis < heapHoldSeconds * 1000L) {
            return highSinceMillis;
        }
        announce("watchdog memory", "heap_percent=" + heapPercent + " used_mb=" + (used >> 20)
                + " max_mb=" + (max >> 20) + " hold_s=" + heapHoldSeconds + " dump=" + dump("memory"));
        Runtime.getRuntime().halt(EXIT_WATCHDOG);
        return highSinceMillis;
    }

    /**
     * 写一份转储，返回落盘路径；写不成时返回一行「未写出 …」，绝不假装成功。
     *
     * <p>内容全部**流式**写盘：先把整个转储拼成一个字符串会额外占掉与转储同样大的内存，
     * 而那正好是内存刹车最不该做的事。
     */
    private String dump(String reason) {
        Path file = gameDirectory.resolve(DUMP_FILE_PREFIX + System.currentTimeMillis() + ".txt");
        try (BufferedWriter out = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            writeHeader(out, file, reason);
            writeKeyState(out);
            writeThreads(out);
            writeNotes(out);
            writeLogTail(out);
            out.flush();
            return file.toString();
        } catch (IOException unwritable) {
            return reportDefect(reason, "转储写不成 " + file + "（" + unwritable + "），现场没有留下文件");
        }
    }

    private void writeHeader(Writer out, Path file, String reason) throws IOException {
        Runtime runtime = Runtime.getRuntime();
        long max = runtime.maxMemory();
        long used = runtime.totalMemory() - runtime.freeMemory();
        out.write("# Unimute 启动期看门狗转储\n");
        out.write("reason=" + reason + "\n");
        out.write("at=" + Instant.now() + " epoch_ms=" + System.currentTimeMillis() + "\n");
        out.write("stage=" + stage + " detail=" + stageDetail + "\n");
        out.write("stage_since_ms=" + stageSinceMillis + " stage_idle_ms=" + (System.currentTimeMillis() - stageSinceMillis)
                + " stage_budget_ms=" + stageBudgetMillis + " since_start_ms=" + (System.currentTimeMillis() - startedAtMillis)
                + "\n");
        out.write("heap_used_mb=" + (used >> 20) + " heap_max_mb=" + (max >> 20)
                + " heap_percent=" + (max > 0 ? used * 100L / max : -1) + "\n");
        out.write("java=" + System.getProperty("java.version", "?") + " os="
                + System.getProperty("os.name", "?") + " game_dir=" + gameDirectory + "\n");
        out.write("watchdog min_stage_s=" + minStageSeconds + " per_class_ms=" + perClassMillis
                + " deadline_s=" + deadlineSeconds + " heap_percent_limit=" + heapPercent
                + " heap_hold_s=" + heapHoldSeconds + "\n");
        out.write("file=" + file + "\n");
        for (String property : PROPERTY_KEYS) {
            out.write(property + "=" + System.getProperty(property, "（未设置）") + "\n");
        }
    }

    /** 转储里附带的系统属性：**只读环境**，不触发任何类加载。 */
    private static final List<String> PROPERTY_KEYS = List.of(
            "unimute.entryJar", "unimute.hostJar", "unimute.mappings", "unimute.modMappings",
            "unimute.repoRoot", "unimute.brand", "unimute.ui.selftest");

    private void writeThreads(Writer out) throws IOException {
        Map<Thread, StackTraceElement[]> stacks = Thread.getAllStackTraces();
        out.write("\n## 线程（" + stacks.size() + " 条）\n");
        for (Map.Entry<Thread, StackTraceElement[]> entry : stacks.entrySet()) {
            Thread thread = entry.getKey();
            out.write("\"" + thread.getName() + "\" id=" + thread.getId() + " state=" + thread.getState()
                    + " daemon=" + thread.isDaemon() + " priority=" + thread.getPriority() + "\n");
            StackTraceElement[] frames = entry.getValue();
            int limit = Math.min(frames.length, FRAMES_PER_THREAD);
            for (int index = 0; index < limit; index++) {
                out.write("    at " + frames[index] + "\n");
            }
            if (frames.length > limit) {
                out.write("    … 另有 " + (frames.length - limit) + " 帧未列出\n");
            }
        }
    }

    /**
     * 两个关键状态位：**固定存在**。缺席写「（未登记）」，不许因为没数据就从转储里消失——
     * 少了它，卡死时既说不出「注册表当时能不能查」，也说不出「已经构造完几个模组」，
     * 而这两件事正是判断责任归属要用的。
     */
    private void writeKeyState(Writer out) throws IOException {
        out.write("\n## 关键状态位\n");
        out.write(NOTE_REGISTRY_ACTIVE + "=" + notes.getOrDefault(NOTE_REGISTRY_ACTIVE, "（未登记）") + "\n");
        out.write(NOTE_MODS_CONSTRUCTED + "=" + notes.getOrDefault(NOTE_MODS_CONSTRUCTED, "（未登记）") + "\n");
    }

    private void writeNotes(Writer out) throws IOException {
        out.write("\n## 宿主侧快照（由启动链在推进时写入，看门狗不回调任何人）\n");
        if (notes.isEmpty()) {
            out.write("（没有登记任何快照）\n");
            return;
        }
        for (Map.Entry<String, String> note : notes.entrySet()) {
            out.write(note.getKey() + "=" + note.getValue() + "\n");
        }
    }

    /** 最近 {@value #LOG_TAIL_LINES} 行游戏日志：只留这么多行，多的立刻丢，绝不留整份日志在内存里。 */
    private void writeLogTail(Writer out) throws IOException {
        Path log = gameDirectory.resolve("logs").resolve("latest.log");
        out.write("\n## 最近 " + LOG_TAIL_LINES + " 行 " + log + "\n");
        if (!Files.isReadable(log)) {
            out.write("（读不到游戏日志：这个文件还不存在，说明游戏还没开始写 latest.log）\n");
            return;
        }
        Deque<String> tail = new ArrayDeque<>(LOG_TAIL_LINES);
        try (var lines = Files.newBufferedReader(log, StandardCharsets.UTF_8).lines()) {
            lines.forEach(line -> {
                if (tail.size() == LOG_TAIL_LINES) {
                    tail.removeFirst();
                }
                tail.addLast(line);
            });
        } catch (IOException unreadable) {
            out.write(reportDefect("log-tail", "日志读到一半失败：" + unreadable) + "\n");
        }
        for (String line : tail) {
            out.write(line + "\n");
        }
    }

    private void writeLine(String line) {
        Writer sink = heartbeat;
        if (sink == null) {
            sink = openHeartbeat();
        }
        try {
            synchronized (this) {
                sink.write(line + "\n");
                sink.flush();
            }
        } catch (IOException unwritable) {
            heartbeat = nullWriter();
            reportDefect("heartbeat", "心跳写不进去（" + unwritable + "），后续心跳只进 stderr");
        }
    }

    private synchronized Writer openHeartbeat() {
        if (heartbeat != null) {
            return heartbeat;
        }
        Path file = gameDirectory.resolve(LOG_FILE_NAME);
        try {
            heartbeat = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException unopenable) {
            heartbeat = nullWriter();
            return reportDefect("heartbeat", "心跳文件打不开 " + file + "（" + unopenable + "），后续心跳只进 stderr",
                    heartbeat);
        }
        return heartbeat;
    }

    /**
     * 报告看门狗自身的缺陷（它写不成文件、转储落不了盘这类）。
     *
     * <p>为什么是一个具名的 sink 而不是 catch 里随便打一行：本项目 SC002 只认「抛出」或「调用拒绝汇名方法」，
     * 随手 catch 后返回兜底值是闸门明文禁止的形态——包括看门狗自己。
     */
    private static <T> T reportDefect(String reason, String detail, T fallback) {
        System.err.println("WATCHDOG_DEFECT reason=" + reason + " detail=" + detail);
        return fallback;
    }

    private static String reportDefect(String reason, String detail) {
        return reportDefect(reason, detail, "未写出 reason=" + reason + " detail=" + detail);
    }

    private void announce(String label, String detail) {
        String machineReadable = label.toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        writeLine(machineReadable + " " + detail + " at=" + System.currentTimeMillis());
        System.err.println(machineReadable + " " + detail);
    }

    private static boolean flag(String property) {
        String raw = System.getProperty(property, "");
        return !raw.isEmpty() && !"0".equals(raw) && !"false".equalsIgnoreCase(raw);
    }

    /**
     * 读一个正整数属性。**故意不用 {@code Integer.parseInt} + catch**：那条 catch 除了「用默认值」之外没有别的处理，
     * 正是被闸门点名的静默吞异常形态。这里手写扫数字，非法值直接回落到默认值并留一行痕迹。
     */
    static int intProperty(String property, int fallback) {
        String raw = System.getProperty(property, "");
        if (raw.isEmpty()) {
            return fallback;
        }
        long value = 0L;
        for (int index = 0; index < raw.length(); index++) {
            char digit = raw.charAt(index);
            if (digit < '0' || digit > '9') {
                System.err.println("WATCHDOG_DEFECT property=" + property + " value=" + raw
                        + " 不是正整数，按默认值 " + fallback + " 处理");
                return fallback;
            }
            value = value * 10L + (digit - '0');
            if (value > Integer.MAX_VALUE) {
                System.err.println("WATCHDOG_DEFECT property=" + property + " value=" + raw + " 越界，按默认值 "
                        + fallback + " 处理");
                return fallback;
            }
        }
        return (int) value;
    }
}
