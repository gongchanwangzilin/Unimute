package net.minecraftforge.eventbus.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记一个事件类可以被取消。
 *
 * <p>上游 eventbus 6.2.33 的 {@code net.minecraftforge.eventbus.api.Cancelable} 是**顶层的注解接口**
 * （不是 {@code Event} 的嵌套类型，与 {@code Event$HasResult} 不同）；{@code javap -v} 的元注解是
 * {@code @Retention(RUNTIME)} 与 {@code @Target(TYPE)}，这里逐项对齐。
 *
 * <p>它必须存在：模组给自己的事件类写 {@code @Cancelable}，而 {@code Event#isCancelable()} 读的就是它
 * （{@code EventListenerHelper.isCancelable}，沿父类向上找）。缺这个类型，一个声明可取消的事件在我们
 * 眼里永远答「不可取消」，模组调 {@code setCanceled} 就会被我们自己抛的异常打死。
 *
 * <p><b>上游 6.2.33 / 已实现</b>：注解本体（无成员）。<b>未实现</b>：无。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Cancelable {
}
