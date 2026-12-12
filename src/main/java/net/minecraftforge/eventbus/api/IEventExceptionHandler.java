package net.minecraftforge.eventbus.api;

/**
 * 派发中某个监听器抛异常时的回调（对标 eventbus-6.2.33 的
 * {@code net.minecraftforge.eventbus.api.IEventExceptionHandler}）。
 *
 * <p><b>上游版本与形状</b>：{@code javap -p -s} 原文——单成员
 * {@code handleException(IEventBus, Event, IEventListener[], int, Throwable): V}。
 * {@code index} 是「第几档的第几个监听器」，{@code listeners} 是本次派发的完整监听器数组，
 * 三个一起才能定位「谁抛的」（只给 {@code Throwable} 的话，日志里只有一个栈，看不出是哪条订阅）。
 *
 * <p><b>实现了</b>：整条公开面（接口无方法体）。{@code EventBus} 的默认实现是把它转成
 * {@code RuntimeException} 抛出——上游同样不让一个监听器的异常静默吞掉整条派发链。
 */
public interface IEventExceptionHandler {

    void handleException(IEventBus bus, Event event, IEventListener[] listeners, int index, Throwable throwable);
}
