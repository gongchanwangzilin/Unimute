package net.minecraftforge.eventbus.api;

/**
 * 监听器句柄（对标 eventbus 6.0.5 的 {@code IEventListener}：{@code void invoke(Event)}）。
 *
 * <p>由总线内部持有；我们的总线只有登记表、没有派发，因此这个类型只用于让调度器接口的描述符成立。
 */
public interface IEventListener {

    void invoke(Event event);
}
