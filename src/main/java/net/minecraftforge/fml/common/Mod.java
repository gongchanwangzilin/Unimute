package net.minecraftforge.fml.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 模组主类注解（对标 Forge 1.20.1 的 {@code net.minecraftforge.fml.common.Mod}）。
 *
 * <p>已实现：{@link #value()}（{@code @Mod("create")} 这种写法）。
 * 未实现：上游的嵌套注解 {@code Mod.EventBusSubscriber}——用到它的模组会在链接期拿到
 * {@code HOST_CLASS_ABSENT} 并点名缺的那个类，而不是被静默忽略。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Mod {

    /** 模组 id。 */
    String value();
}
