package org.spongepowered.asm.mixin;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 测试用桩：@Overwrite，排他注入策略。 */
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.METHOD)
public @interface Overwrite {}
