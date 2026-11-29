package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 上游 {@code @Inject} 的最小垫片。已实现 {@link #method()}、{@link #at()}、{@link #cancellable()}；
 * 未实现的元素（{@code slice}、{@code require}、{@code expect}、{@code locals}、{@code id}、{@code remap}）
 * 由 {@code dev.unimute.inject.InjectParser} 显式拒绝，而不是静默忽略——「带着不生效的注解」比「拒绝」危险。
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Inject {

    /** 目标方法的选择器：方法名，或 {@code 名+描述符}。 */
    String method();

    /** 注入点。缺省时上游语义是 {@code @At("HEAD")}，所以这里必须给默认值而不是让调用方去猜。 */
    At at() default @At("HEAD");

    /** 处理器能否调用 {@code ci.cancel()} 提前返回。 */
    boolean cancellable() default false;
}
