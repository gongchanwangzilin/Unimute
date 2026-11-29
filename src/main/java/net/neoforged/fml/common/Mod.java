package net.neoforged.fml.common;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 模组主类注解（对标 NeoForge 1.20.1 的 {@code net.neoforged.fml.common.Mod}）。
 *
 * <p>已实现：{@link #value()}。未实现：上游的嵌套注解（事件总线订阅者），用到时会拿到
 * {@code HOST_CLASS_ABSENT} 并点名类名。
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Mod {

    /** 模组 id。 */
    String value();
}
