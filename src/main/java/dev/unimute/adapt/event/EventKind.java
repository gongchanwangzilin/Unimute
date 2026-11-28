package dev.unimute.adapt.event;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Fabric 事件类 API 的能力白名单：本适配层只承认 {@code ServerLifecycleEvents} 与 {@code PlayerEvents}
 * 两个类族里的 6 个事件常量，以及每个事件回调接口的唯一方法名。
 *
 * <p>白名单之外的常量——包括同一个类族里没有登记的常量，例如
 * {@code PlayerEvents.RESPAWN}——一律走 {@link EventRule#EVENT_TYPE} 的未映射结果：宿主需要知道
 * 自己漏掉了哪条订阅，不能靠静默跳过把它藏起来。
 *
 * <p>每个事件登记一个规范化事件类型键（{@code server_lifecycle:server_starting}、
 * {@code player:join}）与回调方法名。回调方法名同时是匿名类监听器的校验依据：匿名类必须恰好实现
 * 这一个方法。方法是 Fabric 侧的事实，不随源码里的书写形式变化。
 *
 * <p>{@link #whitelist()} 按 Fabric 常量名排序返回不可变映射，保证查找表与遍历顺序无关。
 */
public enum EventKind {
    SERVER_STARTING(
            "server_lifecycle:server_starting", "ServerLifecycleEvents.SERVER_STARTING", "onServerStarting"),
    SERVER_STARTED("server_lifecycle:server_started", "ServerLifecycleEvents.SERVER_STARTED", "onServerStarted"),
    SERVER_STOPPING("server_lifecycle:server_stopping", "ServerLifecycleEvents.SERVER_STOPPING", "onServerStopping"),
    SERVER_STOPPED("server_lifecycle:server_stopped", "ServerLifecycleEvents.SERVER_STOPPED", "onServerStopped"),
    PLAYER_JOIN("player:join", "PlayerEvents.JOIN", "onJoin"),
    PLAYER_LEAVE("player:leave", "PlayerEvents.LEAVE", "onLeave");

    private static final Map<String, EventKind> WHITELIST = buildWhitelist();

    private final String key;
    private final String fabricConstant;
    private final String callbackMethod;

    EventKind(String key, String fabricConstant, String callbackMethod) {
        this.key = key;
        this.fabricConstant = fabricConstant;
        this.callbackMethod = callbackMethod;
    }

    /** 规范化事件类型，形如 {@code server_lifecycle:server_starting}。 */
    public String key() {
        return key;
    }

    /** Fabric 侧的常量表达式，例如 {@code ServerLifecycleEvents.SERVER_STARTING}。 */
    public String fabricConstant() {
        return fabricConstant;
    }

    /** 该事件的回调接口唯一方法名，例如 {@code onServerStarting}。 */
    public String callbackMethod() {
        return callbackMethod;
    }

    /** Fabric 常量表达式 → 事件种类。白名单外的常量不在映射里。 */
    public static Map<String, EventKind> whitelist() {
        return WHITELIST;
    }

    /** 规范化事件类型 → 事件种类。白名单外的键不在映射里。 */
    public static Map<String, EventKind> byKey() {
        Map<String, EventKind> byKey = new TreeMap<>();
        for (EventKind kind : values()) {
            byKey.put(kind.key, kind);
        }
        return Collections.unmodifiableMap(byKey);
    }

    private static Map<String, EventKind> buildWhitelist() {
        Map<String, EventKind> byConstant = new TreeMap<>();
        for (EventKind kind : values()) {
            byConstant.put(kind.fabricConstant, kind);
        }
        return Collections.unmodifiableMap(byConstant);
    }
}
