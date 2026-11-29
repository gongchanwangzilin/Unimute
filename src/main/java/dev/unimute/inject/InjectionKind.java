package dev.unimute.inject;

/**
 * 注入注解的种类。
 *
 * <p>取值与 {@code schema/umir-v1.schema.json} 的 {@code InjectionStrategy} 对齐，含生成式成员的两个种类：
 * {@code ACCESSOR}（读写目标字段的桥方法）与 {@code INVOKER}（转发到目标方法的桥方法）。
 *
 * <p>两个生成式种类没有注入点，也没有「处理几处匹配」的概念：它们在目标类里<b>新增一个方法</b>，
 * 由 {@link dev.unimute.inject.gen.GeneratedMemberTransform} 写入字节码。出现在其它注解上的种类
 * 仍由 {@link InjectionPlanParser} 判成未映射，不被默默接受。
 */
public enum InjectionKind {
    INJECT,
    REDIRECT,
    OVERWRITE,
    MODIFY_ARG,
    MODIFY_VARIABLE,
    ACCESSOR,
    INVOKER
}
