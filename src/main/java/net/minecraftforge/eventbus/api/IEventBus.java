package net.minecraftforge.eventbus.api;

import java.util.function.Consumer;

/**
 * 事件总线接口（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.eventbus.api.IEventBus}）。
 *
 * <p><b>上游依据</b>：47.4.x 的 {@code IEventBus} 同时提供「登记对象上的 {@code @SubscribeEvent} 方法」
 * 与「直接挂 {@code Consumer} 监听器」两条路。模组两种都会用，字节码里的描述符也不同
 * （{@code addListener(Ljava/lang/Object;)V} 与 {@code addListener(Ljava/util/function/Consumer;)V}
 * 是两个方法），所以两条都必须真的存在——把 {@code Object} 版加宽去「接住」{@code Consumer} 版，
 * 结果是一半模组在链接期拿 {@code NoSuchMethodError}。
 *
 * <p><b>本仓这一份是唯一定义</b>：{@code net/minecraftforge/**} 由宿主加载器独占定义，
 * 所有模组解析到同一个 {@code Class} 对象；同名类型在模组加载器里再生成一份会让
 * 「同一个名字两个类」，跨模组的监听器互不相认（真实事故形态：{@code IllegalAccessError}）。
 *
 * <p><b>实现范围与边界</b>：登记与注销是真的（落到 {@code ForgeBusBridge}，并在加载报告里逐条列出）；
 * 派发<b>没有</b>——Forge 的事件类型（{@code net.minecraftforge.event.*}）与它们的派发时机尚未实现，
 * 所以 {@link #post(Event)} 抛 {@link UnsupportedOperationException} 而不是返回一个假事件：
 * 让模组拿到假事件，比让它在明确的一条缺口上失败贵得多。
 */
public interface IEventBus {

    /** 登记一个对象上的全部 {@link SubscribeEvent} 方法。 */
    void register(Object target);

    /** 注销一个已登记对象。 */
    void unregister(Object target);

    /** 投递一个事件。未实现：我们没有 Forge 事件的派发时机，抛而不是返回假值。 */
    Event post(Event event);

    /** 直接挂一个监听器（上游最常见的写法：{@code bus.addListener(this::onSetup)}）。 */
    void addListener(Consumer<?> listener);

    /** 带优先级的直接监听器。 */
    void addListener(EventPriority priority, Consumer<?> listener);

    /** 直接挂监听器（对象形态，上游用于 {@code EventBusSubscriber} 一类场景）。 */
    default void addListener(EventPriority priority, Object listener) {
        throw new UnsupportedOperationException(
                "本加载器不支持「按对象直接挂监听器」，只支持 Consumer 形态与 @SubscribeEvent 登记: " + listener);
    }
}
