package net.minecraftforge.eventbus.api;

/**
 * 监听器句柄（上游 eventbus 6.2.33 的 {@code net.minecraftforge.eventbus.api.IEventListener}）。
 *
 * <p>{@code javap} 原文：{@code public abstract void invoke(Event);} 与
 * {@code public default String listenerName();}——后者是 6.2.x 才加的默认方法，用来给日志里的监听器起名。
 *
 * <p><b>已实现</b>：{@code invoke}、{@code listenerName}（上游默认实现返回的是本对象的 {@code toString()}，
 * 我们的实现同样是 {@code toString()}，写法不同、行为一致）。<b>未实现</b>：无。
 */
public interface IEventListener {

    void invoke(Event event);

    /** 上游默认方法：用对象自身表示作为监听器名，供派发日志使用。 */
    default String listenerName() {
        return toString();
    }
}
