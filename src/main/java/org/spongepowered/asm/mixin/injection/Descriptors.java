package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 机械移植自 Mixin 0.8.5（1.20.1 世代）的 {@code org.spongepowered.asm.mixin.injection.Descriptors}：
 * {@link Desc} 的容器类型，只为了让 {@code @Repeatable} 成立，成员与上游一致。
 */
@Target({ ElementType.TYPE, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public @interface Descriptors {

    Desc[] value();
}
