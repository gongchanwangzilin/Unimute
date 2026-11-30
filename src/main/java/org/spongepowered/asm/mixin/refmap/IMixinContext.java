package org.spongepowered.asm.mixin.refmap;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.transformer.TargetClassContext;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.refmap.IMixinContext} 声明面。
 *
 * <p>它是 {@code InjectionInfo#getMixin()} / {@code getContext()} 的返回类型——模组的注入器子类
 * （{@code InjectionInfo} 的派生类）几乎必然要拿它去问「我现在正在处理哪个 mixin、哪个目标类」。
 *
 * <p><b>已声明</b>：{@code getMixin}、{@code getClassRef}、{@code getTargetClassRef}、{@code getClassNode}、
 * {@code getTarget}。<b>未声明</b>：{@code getReferenceMapper}、{@code remap}、{@code remapDescriptor}
 * ——要 {@code IReferenceMapper} 与重映射语义，属注入层，不在这里造假。
 */
public interface IMixinContext {

    /** 上游: 正在处理的 mixin。 */
    IMixinInfo getMixin();

    /** 上游: mixin 类的内部名。 */
    String getClassRef();

    /** 上游: 目标类的内部名。 */
    String getTargetClassRef();

    /** 上游: mixin 类的结构索引。 */
    ClassNode getClassNode();

    /** 上游: 目标类的上下文。 */
    TargetClassContext getTarget();
}
