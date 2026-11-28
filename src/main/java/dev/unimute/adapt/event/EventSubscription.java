package dev.unimute.adapt.event;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一条已规范化的事件订阅。
 *
 * <p>回调只用两个静态事实描述：{@code callbackClass} 与 {@code callbackMethod}。
 * <ul>
 *   <li>lambda：{@code callbackClass} 是书写 lambda 的类的简单名，{@code callbackMethod} 是它所在的
 *       可执行体名——方法名，或字节码里的 {@code <clinit>} / {@code <init>}（静态 / 实例初始化块与
 *       字段初始化器）；</li>
 *   <li>匿名类：{@code callbackClass} 是匿名类实现的接口简单名（{@code ServerStarting}），
 *       {@code callbackMethod} 是它唯一声明的方法名（{@code onServerStarting}）。</li>
 * </ul>
 *
 * @param eventType 规范化事件类型，例如 {@code server_lifecycle:server_starting}
 * @param callbackClass 回调所在类或匿名类实现的接口简单名
 * @param callbackMethod 回调方法名，或 lambda 所在的可执行体名
 * @param sourceRef 来源引用，形如 {@code ModLifecycle.java:12}
 */
public record EventSubscription(
        String eventType, String callbackClass, String callbackMethod, String sourceRef) {

    private static final Pattern EVENT_TYPE = Pattern.compile("[a-z0-9_]+:[a-z0-9_]+");

    public EventSubscription {
        requireText(eventType, "eventSubscription.eventType");
        requireText(callbackClass, "eventSubscription.callbackClass");
        requireText(callbackMethod, "eventSubscription.callbackMethod");
        requireText(sourceRef, "eventSubscription.sourceRef");
        if (!EventKind.byKey().containsKey(eventType)) {
            throw new IllegalArgumentException("eventSubscription.eventType 不在能力白名单内: " + eventType);
        }
        if (!EVENT_TYPE.matcher(eventType).matches()) {
            throw new IllegalArgumentException("eventSubscription.eventType 必须是 namespace:path: " + eventType);
        }
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
    }
}
