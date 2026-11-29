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
    INVOKER,
    /** 改常量字的注入（上游 {@code @ModifyConstant}，走 {@code RedirectInjector} 的常量路径）。 */
    MODIFY_CONSTANT;

    /**
     * 这一种类是不是「注入器」：往既有方法里写调用，因此有 {@code require}/{@code expect}/{@code allow}
     * 与 {@code @Group} 这些计数要求。
     *
     * <p>生成式成员（{@code @Accessor}/{@code @Invoker}）在目标类里新增一个方法，上游不给它们建
     * {@code InjectionInfo}，所以也没有 {@code @Group} 这一维。
     */
    public boolean isInjector() {
        return this != ACCESSOR && this != INVOKER;
    }

    /**
     * 这一种类的注入点由<b>常数判别式</b>给出，而不是 {@code @At}：只有 {@code @ModifyConstant}。
     *
     * <p>没有判别式时它一处都定位不到，所以解析器一旦把判别式全拒掉，就不能再产出计划——
     * 造一条不带判别式的计划只会让 {@link InjectionPlan} 的构造期不变式抛出去。
     */
    public boolean requiresConstant() {
        return this == MODIFY_CONSTANT;
    }
}
