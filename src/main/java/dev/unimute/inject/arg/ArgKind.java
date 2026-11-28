package dev.unimute.inject.arg;

/**
 * 实参族注入注解的种类。
 *
 * <p>三者都是"改写一次调用/一个局部变量"的注入，但携带的维度不同：
 *
 * <ul>
 *   <li>{@link #MODIFY_ARG} —— 改一次调用的<b>一个</b>实参，计划必须携带实参序号；</li>
 *   <li>{@link #MODIFY_ARGS} —— 改一次调用的<b>全部</b>实参，没有序号维度，处理器必须是
 *       {@code void(Args)} 形状；</li>
 *   <li>{@link #MODIFY_VARIABLE} —— 改目标方法里的一个局部变量，计划必须携带槽位。</li>
 * </ul>
 *
 * <p>取值与 {@code schema/umir-v1.schema.json} 的 {@code InjectionStrategy} 对齐，但 {@link #MODIFY_ARGS}
 * 在本骨架里不是 UMIR 的独立策略：它落到 UMIR 时仍是 {@code MODIFY_ARG}，本类型只是分析期的精确分类。
 */
public enum ArgKind {
    MODIFY_ARG,
    MODIFY_ARGS,
    MODIFY_VARIABLE
}
