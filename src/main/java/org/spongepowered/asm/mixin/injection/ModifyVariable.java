package org.spongepowered.asm.mixin.injection;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 机械移植自 Mixin 0.8.5（1.20.1 世代）的 {@code org.spongepowered.asm.mixin.injection.ModifyVariable}：
 * 声明、成员、默认值与 {@code @Target}/{@code @Retention} 与上游逐字一致；只去掉上游注释与许可头。
 *
 * <p>为什么垫片必须逐字照抄而不是「能编译就行」：模组按这些注解的**保留期与目标位置**分支
 * （例如 {@code @Shadow} 只能是 METHOD/FIELD，{@code @Pseudo} 是 CLASS 保留而其余是 RUNTIME），
 * 语义错一格会让模组的 mixin 被静默忽略，最后记到模组头上。
 */


@Target({ ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public
@interface ModifyVariable {

    public String[] method() default {};

    public Desc[] target() default {};

    public Slice slice() default @Slice;

    public At at();

    public boolean print() default false;

    public int ordinal() default -1;

    public int index() default -1;

    public String[] name() default {};

    public boolean argsOnly() default false;

    public boolean remap() default true;

    public int require() default -1;

    public int expect() default 1;

    public int allow() default -1;

    public String constraints() default "";

}
