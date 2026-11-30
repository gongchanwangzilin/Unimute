package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 机械移植自 Mixin 0.8.5（1.20.1 世代）的 {@code org.spongepowered.asm.mixin.injection.Desc}：
 * 成员名、默认值与 {@code @Target}/{@code @Retention}/{@code @Repeatable} 与上游逐字一致。
 *
 * <p>这是 {@code @Redirect(target = @Desc(...))} 一类「显式目标描述符」的载体。上游用它做动态选择器
 * （{@code DynamicSelectorDesc}）；解析与匹配属注入层，本类只保证声明面与保留期与上游相同——
 * 缺了它，任何写了 {@code target = @Desc(...)} 的模组在链接期就是 {@code NoClassDefFoundError}。
 */
@Target({ ElementType.TYPE, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
@Repeatable(Descriptors.class)
public @interface Desc {

    public String id() default "";

    public Class<?> owner() default void.class;

    public String value();

    public Class<?> ret() default void.class;

    public Class<?>[] args() default { };

    public int min() default 0;

    public int max() default Integer.MAX_VALUE;
}
