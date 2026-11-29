package net.minecraftforge.eventbus.api;

/**
 * 投递调度器（对标 eventbus 6.0.5 的 {@code IEventBusInvokeDispatcher}：
 * {@code void invoke(IEventListener, Event)}）。
 *
 * <p>上游支持「自己决定怎么把事件交给监听器」。我们没有派发机，所以这个类型只用于让
 * {@code IEventBus#post(Event, IEventBusInvokeDispatcher)} 的描述符成立；该方法是抛的。
 */
public interface IEventBusInvokeDispatcher {

    void invoke(IEventListener listener, Event event);
}
