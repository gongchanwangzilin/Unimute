package org.spongepowered.asm.mixin.injection.selectors;

import org.spongepowered.asm.mixin.refmap.IMixinContext;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.injection.selectors.ISelectorContext}
 * 声明面：选择器解析时「我现在处在哪个 mixin、哪个方法」的上下文。
 *
 * <p><b>已声明</b>：{@code getParent}、{@code getMixin}、{@code getMethod}——语料引用过这三个。
 * <b>未声明</b>：{@code getAnnotation}、{@code getSelectorAnnotation}、{@code getSelectorCoordinate}、
 * {@code remap}——要 {@code IAnnotationHandle} 与重映射语义（我们没作答的类型）。
 */
public interface ISelectorContext {

    /** 上游: 外层上下文（嵌套选择器链）。 */
    ISelectorContext getParent();

    /** 上游: 当前 mixin 上下文。 */
    IMixinContext getMixin();

    /** 上游: 当前方法节点（上游返回 {@code Object}，实现类是 ASM 的 MethodNode）。 */
    Object getMethod();
}
