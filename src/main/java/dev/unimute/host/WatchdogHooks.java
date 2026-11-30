package dev.unimute.host;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 看门狗的接线口：告诉它「现在走到哪一段」「刚构造到第几个模组」。
 *
 * <p>看门狗本体是 L6 的 {@code dev.unimute.boot.watchdog.Watchdog}（在 {@code boot/**}，不归本层）。
 * 这一层只负责在正确的时刻把**字符串与数字快照**递过去——它自己不碰模组类、不触发类加载，
 * 因为卡死之后唯一还有机会说话的就是那条看门狗线程，接线处若顺手多加载一个类，
 * 就等于在最该保持干净的那条路上再插一根引线（真实事故：诊断代码里一次 {@code Class.forName}
 * 让 {@code LogUtils.<clinit>} 以 {@code ClassCircularityError} 死掉，日志上看起来像游戏崩了）。
 *
 * <h2>阶段名只有一份来源</h2>
 * <p>我们**不写阶段 id 字面量**，也不按下标取。调用方给的是看门狗自己的公开常量名
 * （{@code STAGE_CLIENT_JAR} 这类），值从那个字段读出来。一个 id 两份字面量的失效症状是
 * 「看门狗说这个阶段不认识」，看起来像看门狗坏了、其实是名字没对上——所以让它不可能发生。
 *
 * <h2>三种情形，三种处置，且都可计数</h2>
 * <ol>
 *   <li><b>看门狗类不在类路径上</b>（本层分支没有 {@code boot/**} 那批文件）：这是**预期形态**，
 *       不是失败。每一次被跳过的阶段/状态位记一行并带累计计数——「心跳一条都没有」与「我们压根没接」
 *       在日志里必须分得开；</li>
 *   <li><b>看门狗在，但没有这个阶段常量</b>：**这是我们的 bug**（我们问了它不认识的段），
 *       带码 {@code WATCHDOG_STAGE_UNMATCHED} 报出来。静默跳过的后果是某个阶段永远没有心跳，
 *       而那正是真机卡死时最需要的一格；</li>
 *   <li><b>读到了、发出去了</b>：解析成功时打一次 {@code watchdog bridge ready stages=N first=… last=…}，
 *       作为「本侧通道打通」的自证（「心跳真的被看门狗收下」的最终证据是看门狗自己那行）。</li>
 * </ol>
 */
final class WatchdogHooks {

    private static final String OWNER = "dev.unimute.boot.watchdog.Watchdog";

    private static final String COMPONENT = "watchdog-bridge";

    /** 解析结果：有看门狗就是能用的入口；没有就是 {@link AbsentSink}（每次跳过都计数并留一行）。 */
    private static volatile Optional<Sink> sink;

    /** 被跳过的次数（看门狗缺席时）：让「没发出去」可计数，而不是看起来什么都没发生。 */
    private static final AtomicInteger skipped = new AtomicInteger();

    /** 已经报过的名字：每个阶段/状态位只占一行，不按模组刷屏。 */
    private static final java.util.Set<String> reported = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private WatchdogHooks() {}

    static void start(Path gameDirectory) {
        sink().ifPresentOrElse(ready -> ready.start(gameDirectory), () -> skipped("start"));
    }

    /**
     * 一段开始了。
     *
     * @param constantName 看门狗的公开阶段常量名（例如 {@code STAGE_CLIENT_JAR}）——按字段名取，不按下标
     * @param detail 人读的一句话（不含 id，id 看门狗自己会写）
     * @param classCount 该段预计处理的类数（看门狗用它算预算），不知道就给 0
     */
    static void stage(String constantName, String detail, int classCount) {
        sink().ifPresentOrElse(
                ready -> ready.stage(constantName, detail, classCount),
                () -> skipped(constantName));
    }

    /** 两格状态位。键名同样从看门狗的公开常量读，不在这里写第二份。 */
    static void note(String constantName, String value) {
        sink().ifPresentOrElse(
                ready -> ready.note(constantName, value),
                () -> skipped(constantName));
    }

    private static Optional<Sink> sink() {
        Optional<Sink> ready = sink;
        if (ready == null) {
            ready = resolve();
            sink = ready;
        }
        return ready;
    }

    private static Optional<Sink> resolve() {
        try {
            Class<?> owner = Class.forName(OWNER, false, WatchdogHooks.class.getClassLoader());
            Bridge bridge = new Bridge(
                    owner.getMethod("start", Path.class),
                    owner.getMethod("stage", String.class, String.class, int.class),
                    owner.getMethod("note", String.class, String.class),
                    stageOrderOf(owner));
            System.out.println("watchdog bridge ready stages=" + bridge.stageOrder().size()
                    + (bridge.stageOrder().isEmpty()
                            ? "（阶段表为空：所有 stage 都不会发送）"
                            : " first=" + bridge.stageOrder().get(0)
                                    + " last=" + bridge.stageOrder().get(bridge.stageOrder().size() - 1)));
            return Optional.of(bridge);
        } catch (ClassNotFoundException absent) {
            reportDefect("resolve-absent", absent);
            return Optional.of(AbsentSink.INSTANCE);
        } catch (NoSuchMethodException changed) {
            reportDefect("resolve-changed", changed);
            return Optional.of(AbsentSink.INSTANCE);
        }
    }

    /** 读 {@code STAGE_ORDER}（只用于自证条数）；读不出来时由失败汇记一行，然后给空表。 */
    private static List<String> stageOrderOf(Class<?> owner) {
        try {
            Object value = owner.getField("STAGE_ORDER").get(null);
            if (value instanceof List<?> order) {
                return order.stream().filter(String.class::isInstance).map(String.class::cast).toList();
            }
            reportDefect("stage-order-shape", new IllegalStateException("STAGE_ORDER 不是 List<String>：" + value));
            return List.of();
        } catch (NoSuchFieldException | IllegalAccessException | RuntimeException unreadable) {
            reportDefect("stage-order-unreadable", unreadable);
            return List.of();
        }
    }

    /** 一次「我们没发出去」的计数行：同名的只占一行，带着累计次数。 */
    private static void skipped(String what) {
        int total = skipped.incrementAndGet();
        if (reported.add(what)) {
            System.out.println("watchdog skipped what=" + what + " reason=absent total=" + total
                    + "（本层分支上没有看门狗：阶段心跳不存在，本次启动的「卡在哪一段」只能从别的行推）");
        }
    }

    /**
     * 一次转发。看门狗内部抛出的东西**不许吞**：它是观测设备，坏了要立刻看得见，
     * 但也不许把启动打死——所以印一行带码的缺陷行，然后继续。
     */
    private static void invoke(Method method, String what, Object... arguments) {
        try {
            method.invoke(null, arguments);
        } catch (InvocationTargetException | IllegalAccessException | RuntimeException broken) {
            reportDefect(what, broken);
        }
    }

    /**
     * 本类唯一的失败出路：观测侧的每一次失败都从这里出去，**不静默**
     * （静态检查 SC002 抓的就是只赋值/只打印的 catch；SC008 抓同一类里第二个失败汇名）。
     */
    private static void reportDefect(String what, Throwable broken) {
        Throwable cause = broken instanceof InvocationTargetException && broken.getCause() != null
                ? broken.getCause()
                : broken;
        if (what.startsWith("resolve-")) {
            System.out.println("watchdog absent component=" + COMPONENT + " what=" + what + " reason=" + cause
                    + "（没有看门狗时阶段心跳不存在，本次启动的「卡在哪一段」只能从别的行推；"
                    + "后续每一次跳过都会计数）");
            return;
        }
        System.out.println("WATCHDOG_BRIDGE_FAILED: 看门狗的 " + what + " 失败，本次启动继续（观测缺失，不是加载失败）："
                + cause);
    }

    /** 接线口的两条路：真的有看门狗时转发，没有时只计数。 */
    private interface Sink {

        void start(Path gameDirectory);

        void stage(String constantName, String detail, int classCount);

        void note(String constantName, String value);
    }

    /** 看门狗缺席：每次调用只计数（{@link #skipped} 已按名字去重打行）。 */
    private enum AbsentSink implements Sink {

        INSTANCE;

        @Override
        public void start(Path gameDirectory) {
            skipped("start");
        }

        @Override
        public void stage(String constantName, String detail, int classCount) {
            skipped(constantName);
        }

        @Override
        public void note(String constantName, String value) {
            skipped(constantName);
        }
    }

    /** 真的有看门狗：常量名 → 值由看门狗的公开字段回答。 */
    private record Bridge(Method startMethod, Method stageMethod, Method noteMethod, List<String> stageOrder)
            implements Sink {

        @Override
        public void start(Path gameDirectory) {
            invoke(startMethod, "start", gameDirectory);
        }

        @Override
        public void stage(String constantName, String detail, int classCount) {
            constant(constantName).ifPresentOrElse(
                    id -> invoke(stageMethod, "stage", id, detail, classCount),
                    () -> unmatched(constantName, "阶段"));
        }

        @Override
        public void note(String constantName, String value) {
            constant(constantName).ifPresentOrElse(
                    key -> invoke(noteMethod, "note", key, value),
                    () -> unmatched(constantName, "状态位"));
        }

        /** 公开 String 常量的值。 */
        private Optional<String> constant(String fieldName) {
            try {
                Object value = Class.forName(OWNER, false, WatchdogHooks.class.getClassLoader())
                        .getField(fieldName).get(null);
                return value instanceof String text ? Optional.of(text) : Optional.empty();
            } catch (ReflectiveOperationException | RuntimeException absent) {
                reportDefect("constant-absent " + fieldName, absent);
                return Optional.empty();
            }
        }

        /** 我们问了看门狗不认识的常量名：这是**我们的** bug（版本不齐/拼错），带码报出来并计数。 */
        private void unmatched(String constantName, String kind) {
            int total = skipped.incrementAndGet();
            if (reported.add(constantName)) {
                System.out.println("WATCHDOG_STAGE_UNMATCHED: 看门狗没有公开常量 " + constantName + "（" + kind
                        + "），这一格不发送 total=" + total + "；看门狗阶段表=" + stageOrder);
            }
        }
    }
}
