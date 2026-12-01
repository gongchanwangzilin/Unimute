package dev.unimute.host;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 待执行入口点：<b>登记</b>与<b>触发</b>分成两步，且只触发一次。
 *
 * <p>为什么必须分开：原版 {@code net.minecraft.server.Bootstrap.bootStrap()}（mojmap）在
 * {@code net.minecraft.client.main.Main} 里才被调用，而我们在它之前就拿到了模组入口点。
 * 在那之前执行入口点，任何碰原版注册表的模组都会撞 {@code IllegalStateException: Not bootstrapped}，
 * 却会被报成模组缺陷（见 {@link HostFailure#REGISTRY_NOT_BOOTSTRAPPED}）。所以入口点先登记在这里，
 * 由「引导真的发生过」的那一刻触发：
 *
 * <ol>
 *   <li>② 主路：{@code BootstrapHook} 注入到 {@code bootStrap()} 的 RETURN，处理器调 {@link #triggerFromBootstrap()}；</li>
 *   <li>① 兜底：② 装不上时，{@link HostLauncher} 在调 {@code Main} 之前用反射自己引导，
 *       再走同一个触发器（{@link #bootstrapBeforeMain}）。</li>
 * </ol>
 *
 * <p>「只点火一次」由 {@link AtomicBoolean} 保证：RETURN 注入在有多条返回指令的方法上会插入多处，
 * 而引导状态是进程级事实，重复执行入口点等于让模组初始化两遍。守卫让第二、第三次触发返回
 * {@code false}，且一行台账都不多写。
 *
 * <p>登记的有界性：一个 {@code PendingEntrypoints} 实例归属一次加载。{@link #open} 建立当前实例，
 * {@link HostRunner#close()} 结束时 {@link #reset()} 把它作废，因此下一次加载不会读到上一次的登记项。
 */
public final class PendingEntrypoints {

    /** 兜底行的码面：读日志的人据此知道「这次没有钩子，引导是我们自己补的」。 */
    static final String HOOK_UNAVAILABLE = "BOOTSTRAP_HOOK_UNAVAILABLE";

    /** 当前这次加载的登记簿；没有加载在跑时为 {@code null}（触发器于是无对象可点）。 */
    private static PendingEntrypoints current;
    /** 原版引导是否已经发生过（{@code Bootstrap.bootStrap()} 返回过）：兜底的唯一判据。 */
    private static boolean bootstrapped;

    /** 上一次加载的入口点结局：{@link #reset()} 之后仍然可读，报表在游戏退出后才装配。 */
    private static List<EntrypointOutcome> lastOutcomes = List.of();

    private final EntrypointInvoker invoker;
    private final Consumer<String> ledger;
    private final List<Deferred> deferred = new ArrayList<>();
    private final List<String> executed = new ArrayList<>();
    /** 真的执行过的登记项序号：{@link #unexecuted()} 据此指出「差的是哪几条」，不靠字符串反查。 */
    private final Set<Integer> executedIndexes = new LinkedHashSet<>();
    private final List<LoadRefusal> failures = new ArrayList<>();

    /** 失败的登记项：索引 → 码。报表按制品记一维「入口点结局」时用的就是它。 */
    private final Map<Integer, String> failedIndexes = new LinkedHashMap<>();
    /** 触发守卫：第一次 {@link #runPending()} 拿到它，之后所有触发都返回 {@code false}。 */
    private final AtomicBoolean fired = new AtomicBoolean();

    /** 一条登记项：谁（模组）在哪个加载器里要执行哪个入口点。 */
    private record Deferred(String modId, ModClassLoader loader, UmIr.Entrypoint entrypoint) {
        private Deferred {
            Objects.requireNonNull(modId, "deferred.modId");
            Objects.requireNonNull(loader, "deferred.loader");
            Objects.requireNonNull(entrypoint, "deferred.entrypoint");
        }
    }

    private PendingEntrypoints(EntrypointInvoker invoker, Consumer<String> ledger) {
        this.invoker = Objects.requireNonNull(invoker, "invoker");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
    }

    /**
     * 建立本次加载的登记簿，并把它设为当前实例——触发器（{@link #triggerFromBootstrap()}）找的就是它。
     *
     * @param ledger 台账行的落点（一行一条，不打散到多个流里，否则两处日志对不上）
     */
    static synchronized PendingEntrypoints open(EntrypointInvoker invoker, Consumer<String> ledger) {
        PendingEntrypoints session = new PendingEntrypoints(invoker, ledger);
        current = session;
        return session;
    }

    /**
     * 本次加载结束：登记簿与引导事实一起作废，下一次加载从干净状态开始。
     *
     * <p>结局在作废前留一份（{@link #lastOutcomes}）：报表要等游戏退出之后才装配，那一份是它唯一的正例来源——
     * 留的是<b>结局</b>而不是「执行过的类名表」：后者不带失败码，报表里跑败的入口点会只剩一句「没跑到」。
     */
    static synchronized void reset() {
        if (current != null) {
            lastOutcomes = current.outcomes();
        }
        current = null;
        bootstrapped = false;
    }

    /**
     * 本次登记的入口点条数；还没有登记簿时返回 {@code -1}。
     *
     * <p>返回 {@code -1} 而不是 {@code 0}：界面上的 {@code 0/0} 会被读成「这次没有入口点」，
     * 而真实情况是「登记簿还没建起来」，这是两件事，必须能分开。
     */
    public static synchronized int pendingCountSnapshot() {
        PendingEntrypoints session = current;
        return session == null ? -1 : session.deferred.size();
    }

    /** 本次真的执行过的入口点条数；还没有登记簿时返回 {@code -1}（理由同 {@link #pendingCountSnapshot()}）。 */
    public static synchronized int ranCountSnapshot() {
        PendingEntrypoints session = current;
        return session == null ? -1 : session.executed.size();
    }

    /** 本次的入口点级失败（只读快照，顺序即发生顺序）；还没有登记簿时为空。 */
    public static synchronized List<LoadRefusal> failuresSnapshot() {
        PendingEntrypoints session = current;
        return session == null ? List.of() : session.failures();
    }

    /** 登记一个模组的全部入口点（不执行、不打印：一行 total 台账由 {@link #announceDeferred()} 打）。 */
    void register(String modId, ModClassLoader loader, List<UmIr.Entrypoint> entrypoints) {
        for (UmIr.Entrypoint entrypoint : Objects.requireNonNull(entrypoints, "entrypoints")) {
            deferred.add(new Deferred(modId, loader, entrypoint));
        }
    }

    /** 登记台账：{@code entrypoints deferred pending=N}。 */
    /** 这一次登记的模组数（去重）：看门狗写 {@code mods.constructed} 的分母。 */
    private int deferringModCount() {
        return (int) deferred.stream().map(Deferred::modId).distinct().count();
    }

    void announceDeferred() {
        ledger.accept("entrypoints deferred pending=" + deferred.size());
    }

    /**
     * 触发器：真的执行登记项。
     *
     * @return 这一次真的执行了返回 {@code true}；已经触发过（或登记簿已作废）返回 {@code false}
     */
    boolean runPending() {
        if (!fired.compareAndSet(false, true)) {
            return false;
        }
        Set<String> stopped = new LinkedHashSet<>();
        // 构造到第几个模组：看门狗要的就是这个数——「刚加载到哪个模组」是卡死时唯一答不出来的那件事。
        // 数的是**真的进去构造过的模组**，不是入口点条数：一个模组多个入口点时条数会把进度说得比实际靠前。
        int modsConstructed = 0;
        for (int index = 0; index < deferred.size(); index++) {
            Deferred item = deferred.get(index);
            // 失败模组不再执行后续入口点（半个模组跑起来比停在这里更糟），其余模组继续收集证据。
            if (stopped.contains(item.modId())) {
                continue;
            }
            WatchdogHooks.stage("STAGE_MOD_CTOR", item.modId(), 1);
            try {
                executed.add(invoker.invoke(item.loader(), item.modId(), item.entrypoint()).describe());
                executedIndexes.add(index);
                modsConstructed++;
                WatchdogHooks.note("NOTE_MODS_CONSTRUCTED", modsConstructed + "/" + deferringModCount());
            } catch (ModClassLoader.HostFailureException failure) {
                recordFailure(index, item, stopped, refuseFailure(failure.failure()));
            } catch (RuntimeException | LinkageError unclassified) {
                // 模组级失败的边界就在这一层：任何从这个模组的装载/入口点里逃出来的异常都只停它自己，
                // 其余模组继续跑。整场启动只有「宿主自己（加载器、主类）失败」才允许中止——
                // 此前一条类读取的裸 IllegalStateException 就是从这里穿出去，把启动记成了 GAME_MAIN_THREW。
                recordFailure(index, item, stopped, refuseFailure(HostFailure.refuseLoaderGap(
                        EntrypointInvoker.COMPONENT,
                        HostFailure.ENTRYPOINT_UNEXPECTED_FAILURE,
                        "CLS-022",
                        item.modId(),
                        "模组 " + item.modId() + " 的入口点 " + item.entrypoint().slot() + " 执行时逃出一条未分类异常："
                                + describeThrowable(unclassified))));
            }
        }
        // 入口点全部跑完（含失败的）：把「跑完」与「跑到一半」在看门狗那一侧分开。跑完就写满格的分母，
        // 否则卡死与跑完在转储里都是同一个残数。
        WatchdogHooks.note("NOTE_MODS_CONSTRUCTED", modsConstructed + "/" + deferringModCount());
        // 这一行的格式被既有用例逐字断言，不许改；deferred 的条数由上面那行 `entrypoints deferred pending=N` 给出，
        // 失败原因由紧跟的 `entrypoints failed …` 行给出——三者合起来才分得清「没登记」与「登记了没跑成」。
        ledger.accept("entrypoints ran=" + executed.size());
        // 一件制品一行：报表按制品记一维「入口点结局」读的就是这些行（ran / failed(code) / deferred）。
        for (EntrypointOutcome outcome : outcomes()) {
            ledger.accept(outcome.line());
        }
        // 模组在入口点里登记的扩展点（Forge 侧 registerExtensionPoint）：条数 + 类型名。
        // 只报条数的时候，「模组登记了 1 条」与「我们的垫片把登记吞了」在日志里长得一样。
        ledger.accept("extension-points registered=" + dev.unimute.host.shims.ExtensionPoints.size()
                + " types=" + dev.unimute.host.shims.ExtensionPoints.describe());
        // 入口点跑完了，延迟项都登记了，引导也过了：该落地了。它只属于这一次加载，跑完即清。
        RegistryBridge.runAfterEntrypoints();
        return true;
    }

    /** 一条入口点的结局。三态必须分开：没跑与跑败在报表上是两件事。 */
    public record EntrypointOutcome(String modId, String slot, String entrypoint, State state, String code) {

        /** 入口点的三种结局。 */
        public enum State {
            /** 真的跑过了。 */
            RAN,
            /** 跑了但失败；码在 {@link #code} 里。 */
            FAILED,
            /** 登记了却没执行（例如同一模组前面的入口点失败后停掉了）。 */
            DEFERRED
        }

        public EntrypointOutcome {
            Objects.requireNonNull(modId, "outcome.modId");
            Objects.requireNonNull(slot, "outcome.slot");
            Objects.requireNonNull(entrypoint, "outcome.entrypoint");
            Objects.requireNonNull(state, "outcome.state");
            if (state == State.FAILED && (code == null || code.isBlank())) {
                throw new IllegalArgumentException(
                        "失败的入口点必须带码: " + modId + " " + entrypoint);
            }
        }

        /** 一行台账：按制品记一维的表格直接读它，不用再从聚合数字里推。 */
        public String line() {
            return "entrypoints outcome mod=" + modId + " slot=" + slot + " state=" + state
                    + " code=" + (code == null ? "-" : code) + " entrypoint=" + entrypoint;
        }
    }

    /** 本次（或刚刚结束的那一次）每一条入口点的结局，顺序即登记顺序。 */
    List<EntrypointOutcome> outcomes() {
        List<EntrypointOutcome> outcomes = new ArrayList<>();
        for (int index = 0; index < deferred.size(); index++) {
            Deferred item = deferred.get(index);
            String entrypoint = item.entrypoint().className() + "#" + item.entrypoint().methodName()
                    + item.entrypoint().descriptor();
            if (executedIndexes.contains(index)) {
                outcomes.add(new EntrypointOutcome(item.modId(), item.entrypoint().slot().name(), entrypoint,
                        EntrypointOutcome.State.RAN, null));
                continue;
            }
            String code = failedIndexes.get(index);
            outcomes.add(code == null
                    ? new EntrypointOutcome(item.modId(), item.entrypoint().slot().name(), entrypoint,
                            EntrypointOutcome.State.DEFERRED, null)
                    : new EntrypointOutcome(item.modId(), item.entrypoint().slot().name(), entrypoint,
                            EntrypointOutcome.State.FAILED, code));
        }
        return List.copyOf(outcomes);
    }

    /**
     * 一件制品一行的入口点结局：本次没有登记簿时为空。
     *
     * <p>报表模型里没有「入口点」这一维时，「入口点跑成功、没有 mixin」的制品会被记成 UNKNOWN——
     * 把成绩抹掉和把债藏起来一样糟。所以这里把已有的记录原样交出去：
     * 判据只有一套（{@link #runPending()} 里的执行与失败），报表不另算一遍。
     */
    public static synchronized List<EntrypointOutcome> outcomesSnapshot() {
        PendingEntrypoints session = current;
        return session == null ? lastOutcomes : session.outcomes();
    }

    /** 真的执行过的入口点（执行记录，顺序即登记顺序）；未触发时为空。 */
    List<String> executed() {
        return List.copyOf(executed);
    }

    /** 登记条数：与 {@link #announceDeferred()} 打出的 {@code pending=N} 同一个数。 */
    int pendingCount() {
        return deferred.size();
    }

    /** 真的执行过的条数：与 {@link #runPending()} 打出的 {@code ran=N} 同一个数。 */
    int ranCount() {
        return executed.size();
    }

    /**
     * 登记了但没执行的入口点（{@code 模组:类#方法}，顺序即登记顺序）。
     *
     * <p>核对方拿它写「差在哪里」：只说 {@code pending=3 ran=1} 的拒绝记录等于让复查者自己猜是哪两条没跑。
     */
    List<String> unexecuted() {
        List<String> missing = new ArrayList<>();
        for (int index = 0; index < deferred.size(); index++) {
            if (executedIndexes.contains(index)) {
                continue;
            }
            Deferred item = deferred.get(index);
            missing.add(item.modId() + ":" + item.entrypoint().className() + "#" + item.entrypoint().methodName());
        }
        return List.copyOf(missing);
    }

    /** 执行期失败（模组缺陷与宿主缺口都已按三分法折好）；未触发时为空。 */
    List<LoadRefusal> failures() {
        return List.copyOf(failures);
    }

    /**
     * ② 的触发器：{@code Bootstrap.bootStrap()} 的 RETURN 上被调用的就是这一行。
     *
     * <p>先置「已引导」再点火：即使处理器在别的线程上重入，兜底也不会看到「没引导过」而去引导第二次。
     *
     * @return 这一次真的执行了返回 {@code true}；重复触发返回 {@code false}
     */
    public static boolean triggerFromBootstrap() {
        bootstrapped = true;
        PendingEntrypoints session = current;
        return session != null && session.runPending();
    }

    /**
     * ① 的兜底：② 没装上时，在调 {@code Main} 之前用反射把原版引导补上，然后走同一个触发器。
     *
     * <p>判据是<b>我们自己记录的</b>「已引导」事实（{@link #triggerFromBootstrap()} 置位），不去猜
     * {@code Bootstrap} 的私有状态：猜错一次就会引导两次，而原版的守卫只保护它自己那一层。
     *
     * @param bootstrap 反射调用 {@code Bootstrap.bootStrap()} 的动作；只会在需要兜底时被调用
     * @param hook      ② 的落地状态；{@code applied=true} 时调用方应直接跳过本方法
     * @param ledger    台账行的落点
     * @return 真的兜底了返回 {@code true}；已经引导过、什么都没做返回 {@code false}
     */
    static boolean bootstrapBeforeMain(Runnable bootstrap, InjectionWiring.HookStatus hook, Consumer<String> ledger) {
        Objects.requireNonNull(bootstrap, "bootstrap");
        Objects.requireNonNull(hook, "hook");
        Objects.requireNonNull(ledger, "ledger");
        synchronized (PendingEntrypoints.class) {
            if (bootstrapped) {
                return false;
            }
            bootstrapped = true;
            ledger.accept("entrypoints fallback=" + HOOK_UNAVAILABLE + " reason=" + hook.reason());
            bootstrap.run();
            PendingEntrypoints session = current;
            if (session != null) {
                session.runPending();
            }
            return true;
        }
    }

    /** 一条执行期失败折算成拒绝记录；catch 块里的合法出路（静态检查认可的 refuse* 汇）。 */
    private static LoadRefusal refuseFailure(HostFailure failure) {
        return failure.asRefusal();
    }

    /**
     * 落一条模组级失败：记拒绝记录、停掉这个模组后续入口点、并当场打出一行带码的台账。
     *
     * <p>为什么当场打：只在退出时由 {@code requireEntrypointsRan} 报的话，游戏跑到一半就看不到原因，
     * 而「{@code ran=0} 且没有任何一行解释」与「模组根本没有入口点」在日志里长得一模一样。
     */
    /**
     * 一条逃逸异常的可复核描述：类型 + 消息 + {@code cause} + 首两帧。
     *
     * <p>此前只写 {@code toString()}，于是每条 {@code ENTRYPOINT_UNEXPECTED_FAILURE} 都只有一句
     * 「模组 X 抛出 com.example.Something」——首帧与 cause 从未出现过，「模组炸了」与「我们炸了」压成同一句话。
     */
    static String describeThrowable(Throwable thrown) {
        StringBuilder text = new StringBuilder(String.valueOf(thrown));
        Throwable cause = thrown.getCause();
        if (cause != null) {
            text.append(" | cause=").append(cause);
        }
        StackTraceElement[] frames = thrown.getStackTrace();
        for (int i = 0; i < Math.min(2, frames.length); i++) {
            text.append(" | at ").append(frames[i]);
        }
        return text.toString();
    }

    private void recordFailure(int index, Deferred item, Set<String> stopped, LoadRefusal refusal) {
        failures.add(refusal);
        failedIndexes.put(index, refusal.code());
        stopped.add(item.modId());
        ledger.accept("entrypoints failed mod=" + item.modId() + " slot=" + item.entrypoint().slot() + " "
                + dev.unimute.failure.RefusalLine.fields()
                        .code(refusal.code()).subject(refusal.subject()).detail(refusal.detail()).render());
    }
}
