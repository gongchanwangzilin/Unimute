package dev.unimute.host;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * 看门狗的接线口：告诉它「现在走到哪一段」「刚构造到第几个模组」。
 *
 * <p>看门狗本体是 L6 的 {@code dev.unimute.boot.watchdog.Watchdog}（在 {@code boot/**}，不归本层）。
 * 这一层只负责在正确的时刻把**字符串与数字快照**递过去——它自己不碰模组类、不触发类加载，
 * 因为卡死之后唯一还有机会说话的就是那条看门狗线程，接线处若顺手多加载一个类，
 * 就等于在最该保持干净的那条路上再插一根引线（真实事故：诊断代码里一次 {@code Class.forName}
 * 让 {@code LogUtils.<clinit>} 以 {@code ClassCircularityError} 死掉，日志上看起来像游戏崩了）。
 *
 * <h2>阶段名只有一份来源：看门狗自己的 {@code STAGE_ORDER}</h2>
 * <p>我们<b>不写阶段 id 字面量</b>。调用方给的是「这一段叫什么」的**段名**（{@code client-jar}），
 * 完整 id 从看门狗的 {@code STAGE_ORDER} 里按「冒号后面的那一段」唯一匹配出来。
 * 一个 id 两份字面量的失效症状是「看门狗说这个阶段不认识」，看起来像看门狗坏了、其实是名字没对上，
 * 而这种错只能靠人手核对发现——所以干脆让它不可能发生。
 *
 * <p>匹配不到（看门狗改过段名、或者根本不在）时打一行 {@code WATCHDOG_STAGE_UNMATCHED} 并且**不发送**
 * 那一格：发送一个看门狗不认识的 id 只会换来一条更难读的告警，而我们要的信息（这一段没心跳）
 * 已经由我们这行说清楚了。
 *
 * <p><b>为什么用反射而不是直接 import</b>：{@code boot/**} 属于 L6，两条层分支各自独立推进。
 * 直接引用会让本层的树在没有 L6 那批文件时编译不过（层与层之间不该有编译期耦合），
 * 反射加一行「缺席」自证则两种树都能编。缺席时**只印一次** {@code watchdog absent …}。
 */
final class WatchdogHooks {

    private static final String OWNER = "dev.unimute.boot.watchdog.Watchdog";

    private static final String COMPONENT = "watchdog-bridge";

    /** 解析结果：{@code present} 是能用的入口，{@code absent} 是「这一次没有看门狗」的理由。 */
    private static volatile Optional<Bridge> bridge;

    private static volatile String absentReason = "";

    /** 已经报过「这个段名对不上看门狗的表」的段名：一行一个，不刷屏。 */
    private static final java.util.Set<String> unmatchedReported = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private WatchdogHooks() {}

    static void start(Path gameDirectory) {
        bridge().ifPresent(ready -> invoke(ready.start(), "start", gameDirectory));
    }

    /**
     * 一段开始了。
     *
     * @param constantName 看门狗的公开阶段常量名（例如 {@code STAGE_CLIENT_JAR}）——**按字段名取，不按下标**：
     *                 顺序是看门狗自己的事，L6 以后调整下标不该让我们失配
     * @param detail 人读的一句话（不含 id，id 看门狗自己会写）
     * @param classCount 该段预计处理的类数（看门狗用它算预算），不知道就给 0
     */
    static void stage(String constantName, String detail, int classCount) {
        Optional<Bridge> ready = bridge();
        if (ready.isEmpty()) {
            return;
        }
        Optional<String> id = ready.get().constant(constantName);
        if (id.isEmpty()) {
            if (unmatchedReported.add(constantName)) {
                System.out.println("WATCHDOG_STAGE_UNMATCHED: 看门狗没有公开常量 " + constantName
                        + "，这一段的心跳不发送（发一个它不认识的 id 只会换来更难读的告警）；阶段表="
                        + ready.get().stageOrder());
            }
            return;
        }
        invoke(ready.get().stage(), "stage", id.get(), detail, classCount);
    }

    /** 两格状态位。键名同样从看门狗的公开常量读，不在这里写第二份。 */
    static void note(String constantName, String value) {
        Optional<Bridge> ready = bridge();
        if (ready.isEmpty()) {
            return;
        }
        Optional<String> key = ready.get().constant(constantName);
        if (key.isEmpty()) {
            if (unmatchedReported.add(constantName)) {
                System.out.println("WATCHDOG_STAGE_UNMATCHED: 看门狗没有公开常量 " + constantName
                        + "，这一格状态位不登记");
            }
            return;
        }
        invoke(ready.get().note(), "note", key.get(), value);
    }

    private static Optional<Bridge> bridge() {
        Optional<Bridge> ready = bridge;
        if (ready == null) {
            ready = resolve();
            bridge = ready;
        }
        return ready;
    }

    private static Optional<Bridge> resolve() {
        try {
            Class<?> owner = Class.forName(OWNER, false, WatchdogHooks.class.getClassLoader());
            List<String> order = stageOrderOf(owner);
            // 本侧自证：解析到了看门狗、也读到了它的阶段表。「心跳通道打通」的最终证据是看门狗自己那行
            // （L6 的 `watchdog stages=19 first=… last=…`），但这行先把「我们这边通不通」分开——
            // 两行都没有就说明一个阶段都没发出去，那比某一段没心跳严重得多。
            System.out.println("watchdog bridge ready stages=" + order.size()
                    + (order.isEmpty() ? "（阶段表为空：所有 stage 都不会发送）" : ""));
            return Optional.of(new Bridge(
                    owner.getMethod("start", Path.class),
                    owner.getMethod("stage", String.class, String.class, int.class),
                    owner.getMethod("note", String.class, String.class),
                    order));
        } catch (ClassNotFoundException absent) {
            reportDefect("resolve-absent", absent);
        } catch (NoSuchMethodException changed) {
            reportDefect("resolve-changed", changed);
        }
        return Optional.empty();
    }

    /** 读 {@code STAGE_ORDER}；读不出来就给空表（之后每一次 stage 都会报 {@code UNMATCHED}，一次一段）。 */
    private static List<String> stageOrderOf(Class<?> owner) {
        try {
            Field field = owner.getField("STAGE_ORDER");
            Object value = field.get(null);
            if (value instanceof List<?> order) {
                return order.stream().filter(String.class::isInstance).map(String.class::cast).toList();
            }
        } catch (NoSuchFieldException | IllegalAccessException | RuntimeException unreadable) {
            reportDefect("stage-order-unreadable", unreadable);
        }
        return List.of();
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
     * 本类唯一的失败汇：观测侧的每一次失败都从这里出去，**不静默**（静态检查 SC002 抓的就是只赋值/只打印的 catch）。
     *
     * <p>{@code resolve-absent} / {@code resolve-changed} 是「这一次没有看门狗」的两档——它们不是加载失败，
     * 所以措辞里写明「本次启动继续」，但仍然是可计数的一行，而不是一句被吞掉的日志。
     */
    private static void reportDefect(String what, Throwable broken) {
        Throwable cause = broken instanceof InvocationTargetException && broken.getCause() != null
                ? broken.getCause()
                : broken;
        if ("resolve-absent".equals(what) || "resolve-changed".equals(what)) {
            absentReason = cause.toString();
            System.out.println("watchdog absent component=" + COMPONENT + " what=" + what + " reason=" + cause
                    + "（没有看门狗时阶段心跳不存在，本次启动的「卡在哪一段」只能从别的行推）");
            return;
        }
        System.out.println("WATCHDOG_BRIDGE_FAILED: 看门狗的 " + what + " 失败，本次启动继续（观测缺失，不是加载失败）："
                + cause);
    }

    /** 解析到的入口 + 看门狗公开的阶段表；{@code STAGE_ORDER} 是阶段名的唯一来源。 */
    private record Bridge(Method start, Method stage, Method note, List<String> stageOrder) {

        /** 公开 String 常量的值（{@code NOTE_REGISTRY_ACTIVE} 这类）。 */
        Optional<String> constant(String fieldName) {
            try {
                Field field = Class.forName(OWNER, false, WatchdogHooks.class.getClassLoader())
                        .getField(fieldName);
                Object value = field.get(null);
                return value instanceof String text ? Optional.of(text) : Optional.empty();
            } catch (ReflectiveOperationException | RuntimeException absent) {
                reportDefect("constant-absent " + fieldName, absent);
                return Optional.empty();
            }
        }
    }
}
