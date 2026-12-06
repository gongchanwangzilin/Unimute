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

    /**
     * 目标方法的选择器：方法名，或 {@code 名+描述符}。
     *
     * <p><b>类型必须是数组</b>：上游 mixin 0.8.5 的原文是 {@code method ()[Ljava/lang/String;}
     * （{@code javap -p -s}，access 带 {@code ACC_ANNOTATION}）。写成单体 {@code String} 时，
     * {@code @Inject(method = {"a","b"})} 这种多目标形态在注解值上是**数组**，与我们声明的类型不符，
     * 模组侧链接/读取会落到「一个目标都没有」。
     *
     * <p>单体写法 {@code @Inject(method = "a")} 在数组类型下依然合法（单元素数组），所以不需要保留两套。
     */
    String[] method() default {};

    /** 注入点。缺省时上游语义是 {@code @At("HEAD")}，所以这里必须给默认值而不是让调用方去猜。 */
    At at() default @At("HEAD");

    /** 处理器能否调用 {@code ci.cancel()} 提前返回。 */
    boolean cancellable() default false;
}
