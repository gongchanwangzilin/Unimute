package net.minecraftforge.client.event;

import net.minecraft.class_368;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.ToastAddEvent}
 *
 * <p>客户端把一个 {@code Toast}（右上角那种小弹窗，解锁进度/配方时出现）塞进队列之前派发。
 * {@code Toast} = {@code class_368}（上游是接口；intermediary jar 里 {@code net.minecraft.class_368}
 * 确为 {@code public interface}，含 {@code field_2207} 等常量）。
 *
 * <p><b>注解归属照抄上游</b>：类上只有 {@code @Cancelable}，<b>没有</b> {@code @HasResult}
 * （上游源码的 import 里虽然出现 {@code Event}，但类声明只带 {@code @Cancelable}）。
 * 取消 = 这个 toast 不入队，于是永远不渲染。给这里补 {@code @HasResult} 会让
 * {@code hasResult()} 从上游的 {@code false} 变成 {@code true}，模组按结果分支时行为分叉。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28 {@code javap}）：
 * {@code ToastAddEvent(Toast)}、{@code getToast()}、字段 {@code private final Toast toast}。
 * 构造器与访问器都不做上游没有的判空——上游原样持有引用，这里也原样持有。
 *
 * <p><b>未实现</b>：派发本身（上游挂在 {@code ToastComponent#addToast} 的入队路径上）。
 * 派发接上之前模组登记的这个监听器不会被调用——那是「我们还没做」，不是模组的问题；
 * 这里不伪造 {@code getToast()} 的返回值，也不吞掉任何事件。
 */
@Cancelable
public class ToastAddEvent extends Event {

    private final class_368 toast;

    public ToastAddEvent(class_368 toast) {
        this.toast = toast;
    }

    public class_368 getToast() {
        return toast;
    }
}
