package dev.unimute.host.builtin;

import dev.unimute.host.ClientHooks;
import dev.unimute.host.HostBridge;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 客户端 tick 的产品派发点：{@link ClientTickHook} 每 tick 调这里一次，这里调宿主真正装上的钩子表。
 *
 * <p><b>为什么需要它</b>：{@code ClientHooks#fireTick} 此前只在无游戏的命令行路径
 * （{@code HostRunner.execute}）里被调用。产品接缝 {@code HostLauncher#bindInGame} 把
 * {@code clientHooks} 装上了、模组的 {@code ClientTickEvents.<PHASE>.register(...)} 也登记成功了，
 * 但**没有任何一行代码在游戏里派发**——模组的 tick 钩子在真游戏里永不触发，日志里也没有一行说明。
 * 「注册成功了、永远不会被调用」是本项目最贵的一类静默：模组少功能，玩家以为是加载器坏了。
 *
 * <p><b>自证行</b>：每次真正派发都打一行 {@code client-tick … dispatched=N …}，把「装了几条、调到了几条、
 * 没接上几条、抛了几条」写在同一行上。首次必打，之后按 {@value #THROTTLE_TICKS} 个 tick 节流一次
 * （20 tps，约一分钟一行）；有失败时**每次必打**——失败不是常态，节流它等于藏账。
 * 只打一行而不打每一条监听器：{@code dispatched} 是这一行的数，逐条证据在宿主台账里。
 *
 * <p><b>为什么节流而不是每 tick 一行</b>：tick 每秒 20 次，每行都打会把日志与报告冲垮，
 * 而「有没有派发」这个事实一行就够证明。
 */
public final class ClientTickDispatch {

    /** 原版客户端 tick 开始（与 {@code ClientHook.TICK} 的锚点同一套常量）。 */
    static final String START = "START_CLIENT_TICK";

    /** 原版客户端 tick 结束。 */
    static final String END = "END_CLIENT_TICK";

    /** 自证行的节流窗口（tick 数）：约一分钟（20 tps）一行。 */
    static final long THROTTLE_TICKS = 1200L;

    private static final AtomicLong DISPATCHES = new AtomicLong();

    /** 已经打过「首次」自证行的锚点：首次必打，之后交给节流。 */
    private static final Set<String> LOGGED_FIRST = ConcurrentHashMap.newKeySet();

    private ClientTickDispatch() {
    }

    /** 原版 {@code Minecraft#tick} 的 HEAD：客户端 tick 开始。 */
    public static void start(Object client, int forgeDelivered) {
        dispatch(START, client, forgeDelivered);
    }

    /** 原版 {@code Minecraft#tick} 的 RETURN：客户端 tick 结束。 */
    public static void end(Object client, int forgeDelivered) {
        dispatch(END, client, forgeDelivered);
    }

    /**
     * 派发一次（无游戏路径：{@code HostRunner} 与命令行夹具走这条），Forge 总线这一档按 0 条记账。
     *
     * <p>为什么 0 条不算撒谎：这条路径根本没有游戏循环，也就没有
     * {@code TickEvent.ClientTickEvent} 的派发点，Forge 侧确实一条都没投出去——自证行上写 {@code forge=0}
     * 是事实。真的在游戏里被调用的那条是 {@link #dispatch(String, Object, int)}。
     *
     * @return 三栏结果（调用成功 / 接不到监听器 / 监听器抛异常），调用方要判决时读它
     */
    static ClientHooks.TickDispatch dispatch(String point, Object client) {
        return dispatch(point, client, 0);
    }

    /**
     * 派发一次并把自证行打出来。
     *
     * <p>参数收 {@code Object} 而不是 {@code class_310}：注入处理器由引擎按 public 成员解析，
     * 而那个解析面看不到 {@code net.minecraft}；上下文对象原样交给监听器（上游语义就是它）。
     *
     * @param forgeDelivered 同一 tick 里 Forge 总线（{@code TickEvent.ClientTickEvent}）真的投出去的条数
     * @return 三栏结果（调用成功 / 接不到监听器 / 监听器抛异常），调用方要判决时读它
     */
    static ClientHooks.TickDispatch dispatch(String point, Object client, int forgeDelivered) {
        ClientHooks.TickDispatch dispatched = HostBridge.fireClientTick(point, client);
        long dispatchNumber = DISPATCHES.incrementAndGet();
        boolean first = LOGGED_FIRST.add(point);
        boolean failing = !dispatched.failures().isEmpty();
        if (first || failing || dispatchNumber % (THROTTLE_TICKS * 2) == 0) {
            System.out.println(line(point, dispatched, dispatchNumber, forgeDelivered));
        }
        return dispatched;
    }

    /**
     * 自证行的唯一形态：装了 N 条、调到 M 条、没接上 K 条、抛了 J 条，外加 Forge 总线这一 tick 投出去几条。
     *
     * <p>{@code forge=0} 是结论而不是缺省：它说明这一 tick 没有任何 Forge 监听器收到
     * {@code TickEvent.ClientTickEvent}——要么没有模组订阅，要么订阅登记没进总线。两者都该被看见。
     */
    private static String line(String point, ClientHooks.TickDispatch dispatched, long dispatchNumber,
            int forgeDelivered) {
        return "client-tick point=" + point
                + " dispatched=" + dispatched.delivered().size()
                + " hooks=" + HostBridge.clientHookCount()
                + " unresolved=" + dispatched.unresolved().size()
                + " failures=" + dispatched.failures().size()
                + " forge=" + forgeDelivered
                + " n=" + dispatchNumber;
    }

    /**
     * 丢掉节流状态（下一次派发再打一次「首次」自证行）。
     *
     * <p>产品侧的唯一调用点是 {@code HostBridge.reset()}——一次运行结束时清掉钩子表的同一刻。
     * 不清的后果很具体：同一进程里第二次启动的日志一行派发证据都没有，而「没打过这一行」
     * 与「根本没派发」在日志上长得一模一样。
     */
    public static void resetEvidence() {
        LOGGED_FIRST.clear();
        DISPATCHES.set(0);
    }
}
