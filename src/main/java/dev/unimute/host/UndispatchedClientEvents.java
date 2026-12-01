package dev.unimute.host;

import java.util.Map;
import java.util.Optional;

/**
 * 「我们知道存在、但按裁定永不派发」的客户端外观定制事件类型。
 *
 * <p><b>为什么要有一张表，而不是把这三条留在文档里</b>：主管线对每一个 {@code @SubscribeEvent} 都会产一条
 * {@code EVENT_UNMAPPED}（「派发路径没接上」）。对这三条事件来说那句话是**错的**——它们不是还没接，
 * 是**决定不接**：接管原版 GUI 渲染（F3 调试文字、聊天叠加层、Boss 血条进度）等于把原版绘制流程整条搬到我们这里，
 * 收益是几个模组的叠加文字，代价是渲染组（Sodium/Iris）的崩溃面。裁定走「乙」：不接管，登记能力缺口。
 *
 * <p>所以命中这三条时要打**带自己码**的一行，让玩家与开发者一眼看出「这是我们的选择，不是漏接」。
 * 触发条件只有一个：**有制品订阅了我们不会派发的事件类型**；没人订阅时本表一条都不产出
 * （不打印的常量就是注释，不是能力边界）。
 *
 * <h2>引用面（2026-12-01 语料实测）</h2>
 *
 * <p>{@code CustomizeGuiOverlayEvent} 在两套语料里的命中数：{@code r13/corpus}（1.20.1，38 件）**0 件**、
 * {@code round20/corpus}（1.21.1，45 件）**0 件**；扫描方式是逐个 jar 的字节 grep 该事件内部名的简单名。
 * 也就是说这条缺口目前在手上语料里**没有触发者**——它仍然是真缺口（玩家会装我们没见过的模组），
 * 但报告里不许把它写成「有制品受影响」。
 *
 * <h2>登记状态</h2>
 *
 * <p>{@code CLIENT_GUI_CUSTOMIZE_UNDISPATCHED} 目前只是本层的产出码，**尚未**登记进
 * {@code dev.unimute.failure.CapabilityGapCodes}（那是 L1 的路径，需转 主）。在那之前
 * 报表按码聚合时它会落在「未登记码」一栏，这一点在交付报告里写明。
 */
final class UndispatchedClientEvents {

    /** 缺口码：制品订阅了我们按裁定永不派发的外观定制事件。 */
    static final String CODE = "CLIENT_GUI_CUSTOMIZE_UNDISPATCHED";

    /** 内部名 → 人话（进 detail，玩家读得懂的那一句）。 */
    private static final Map<String, String> UNDISPATCHED = Map.of(
            "net/minecraftforge/client/event/CustomizeGuiOverlayEvent$DebugText",
            "F3 调试文字叠加层",
            "net/minecraftforge/client/event/CustomizeGuiOverlayEvent$Chat",
            "聊天叠加层",
            "net/minecraftforge/client/event/CustomizeGuiOverlayEvent$BossEventProgress",
            "Boss 血条进度");

    private UndispatchedClientEvents() {
    }

    /** 该事件类型是不是我们永不派发的那三条之一；是则给人话理由。 */
    static Optional<String> reason(String eventTypeInternalName) {
        if (eventTypeInternalName == null || eventTypeInternalName.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(UNDISPATCHED.get(eventTypeInternalName));
    }

    /**
     * 回调描述符的第一个形参若是对象类型，取它的内部名；否则给空串。
     *
     * <p>空串的含义是「第一个形参不是对象」（无参、或基本类型），不是「没解析出来」——两者在这里的后果一样：
     * 落不进本表，由通用 {@code EVENT_UNMAPPED} 那条兜着。
     */
    static String firstObjectParam(String descriptor) {
        if (descriptor == null || descriptor.length() < 3 || descriptor.charAt(0) != '(') {
            return "";
        }
        int end = descriptor.indexOf(';');
        if (descriptor.charAt(1) != 'L' || end < 0) {
            return "";
        }
        return descriptor.substring(2, end);
    }
}
