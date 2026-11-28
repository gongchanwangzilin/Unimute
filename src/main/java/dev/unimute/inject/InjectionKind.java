package dev.unimute.inject;

/**
 * 注入注解的种类。
 *
 * <p>取值与 {@code schema/umir-v1.schema.json} 的 {@code InjectionStrategy} 对齐，但**不含 {@code INVOKER}**：
 * {@code @Invoker} 在本骨架里没有解析器，出现在 Mixin 类上会被记为未映射注解而不是被默默接受。
 */
public enum InjectionKind {
    INJECT,
    REDIRECT,
    OVERWRITE,
    MODIFY_ARG,
    MODIFY_VARIABLE,
    ACCESSOR
}
