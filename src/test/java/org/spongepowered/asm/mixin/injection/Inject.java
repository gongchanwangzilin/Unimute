package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 测试用桩：{@code @Inject}，带 method 选择器数组。
 *
 * <p><b>为什么这里还有 {@link #at()}。</b>它是垫片（{@code src/main/java/org/spongepowered/...}）的**测试侧影子**：
 * 夹具类只需要编过、注解由引擎按描述符从字节里读，所以这一份只声明夹具会用到的东西。此前它没有 {@code at()}，
 * 于是任何想表达「目标在、注入点零匹配」的夹具都编不过——要在 {@code @Inject} 上写注入点就必须扩这一份，
 * 而形状必须与主垫片一致（{@code at() default @At("HEAD")}），否则两份描述符会分叉。
 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Inject {
    String[] method() default {};

    At at() default @At("HEAD");
}
