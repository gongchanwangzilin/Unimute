package dev.unimute.host;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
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
 * <p><b>为什么用反射而不是直接 import</b>：{@code boot/**} 属于 L6，两条层分支各自独立推进。
 * 直接引用会让本层的树在没有 L6 那批文件时编译不过（层与层之间不该有编译期耦合），
 * 反射加一行「缺席」自证则两种树都能编。缺席时**只印一次**：
 * {@code watchdog absent …}——「没接线」和「接了线但看门狗没说话」在报表上必须是两句话。
 *
 * <p>注意：{@code stage}/{@code note} 的语义完全由看门狗定义（阶段名、预算、转储），
 * 这里只是转发，不做任何取舍——阶段名与看门狗自己的 {@code STAGE_ORDER} 对齐。
 */
final class WatchdogHooks {

    private static final String OWNER = "dev.unimute.boot.watchdog.Watchdog";

    private static final String COMPONENT = "watchdog-bridge";

    /** 解析结果：{@code present} 是能用的入口，{@code absent} 是「这一次没有看门狗」的理由。 */
    private static volatile Optional<Bridge> bridge;

    private static volatile String absentReason = "";

    private WatchdogHooks() {}

    /** 打开客户端 jar 之前的阶段名：看门狗的段序里这一段之后才是模组扫描。 */
    static final String STAGE_CLIENT_JAR = "boot:client-jar";

    /** 模组扫描（转换 + 预检装配）这一段。 */
    static final String STAGE_MODS_SCAN = "boot:mods-scan";

    /** 注册表激活完成的那一刻。 */
    static final String STAGE_REGISTRY_ACTIVE = "boot:registry-active";

    /** 每个模组构造（入口点执行）之前。 */
    static final String STAGE_MOD_CTOR = "mod:mod-ctor";

    static final String NOTE_REGISTRY_ACTIVE = "registry.active";

    static final String NOTE_MODS_CONSTRUCTED = "mods.constructed";

    /** 看门狗要写 {@code <gameDir>/unimute-watchdog.log}；拿不到游戏目录时它自己会拒，这里只转发。 */
    static void start(Path gameDirectory) {
        bridge().ifPresent(ready -> invoke(ready.start(), "start", gameDirectory));
    }

    /** 一段开始了：{@code classCount} 是该段预计处理的类数（看门狗用它算预算），不知道就给 0。 */
    static void stage(String stage, String detail, int classCount) {
        bridge().ifPresent(ready -> invoke(ready.stage(), "stage", stage, detail, classCount));
    }

    /** 两格状态位。 */
    static void note(String key, String value) {
        bridge().ifPresent(ready -> invoke(ready.note(), "note", key, value));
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
            return Optional.of(new Bridge(
                    owner.getMethod("start", Path.class),
                    owner.getMethod("stage", String.class, String.class, int.class),
                    owner.getMethod("note", String.class, String.class)));
        } catch (ClassNotFoundException absent) {
            absentReason = "类不在本类加载器可见范围：" + absent.getMessage();
            // 「看门狗不在」是合法形态（boot/** 与本批不同源时就会这样），但它必须走本类的失败汇，
            // 不能只在 catch 里赋个值就算处理过——那正是 SC002 挡的「静默处理」。
            reportDefect("resolve-absent", absent);
        } catch (NoSuchMethodException changed) {
            absentReason = "类在，但签名对不上（看门狗改了 API？）：" + changed.getMessage();
            reportDefect("resolve-signature", changed);
        }
        System.out.println("watchdog absent component=" + COMPONENT + " reason=" + absentReason
                + "（没有看门狗时阶段心跳不存在，本次启动的「卡在哪一段」只能从别的行推）");
        return Optional.empty();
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

    private static void reportDefect(String what, Throwable broken) {
        Throwable cause = broken instanceof InvocationTargetException && broken.getCause() != null
                ? broken.getCause()
                : broken;
        System.out.println("WATCHDOG_BRIDGE_FAILED: 看门狗的 " + what + " 调用失败，本次启动继续（观测缺失，不是加载失败）："
                + cause);
    }

    /** 解析到的三个入口；{@code null} 表示没有看门狗。 */
    private record Bridge(Method start, Method stage, Method note) {}
}
