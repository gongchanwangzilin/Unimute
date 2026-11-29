package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 上游 {@code @At} 的最小垫片：注入点种类。已实现 {@link #value()}（{@code "HEAD"} / {@code "RETURN"} /
 * {@code "TAIL"} / {@code "INVOKE"} …）。未实现的元素（{@code target}、{@code ordinal}、{@code shift}、
 * {@code slice}）本仓解析器不读；带了也只是被忽略，不会假装它生效。
 */
@Retention(RetentionPolicy.CLASS)
@Target({})
public @interface At {

    /** 注入点种类，取值与上游一致。 */
    String value();
}
