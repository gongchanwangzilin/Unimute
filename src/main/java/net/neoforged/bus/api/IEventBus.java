package net.neoforged.bus.api;

/**
 * 事件总线接口（对标 NeoForge 1.20.1 的 {@code net.neoforged.bus.api.IEventBus}）。
 *
 * <p>已实现：{@link #register(Object)}、{@link #unregister(Object)}、{@link #post(Event)}。
 * 未实现：直接挂监听器的重载（与「按注解登记对象」的形态不符），抛 {@link UnsupportedOperationException}。
 */
public interface IEventBus {

    /** 登记一个对象上的全部 {@link SubscribeEvent} 方法。 */
    void register(Object target);

    /** 注销一个已登记对象。 */
    void unregister(Object target);

    /** 投递一个事件。 */
    Event post(Event event);

    /** 未实现：直接挂监听器。 */
    default void addListener(EventPriority priority, Object listener) {
        throw new UnsupportedOperationException(
                "本加载器只支持「按 @SubscribeEvent 登记对象」，不支持直接挂监听器: " + listener);
    }
}
