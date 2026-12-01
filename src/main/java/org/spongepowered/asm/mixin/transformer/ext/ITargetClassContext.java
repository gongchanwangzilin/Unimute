package org.spongepowered.asm.mixin.transformer.ext;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.transformer.ext.ITargetClassContext}
 * 声明面：扩展点在变换阶段拿到的「目标类上下文」。
 *
 * <p><b>已声明</b>：{@code getClassNode}（28 制品）、{@code getClassInfo}（1 制品）。
 * 上游另有 {@code getMixins}/{@code getTargetClassRef}——要 mixin 的类集合，我们不复刻那套上下文。
 */
public interface ITargetClassContext {

    /** 上游: 目标类的结构索引。 */
    ClassNode getClassNode();

    /** 上游: 目标类的结构信息（继承链/成员表）。 */
    ClassInfo getClassInfo();
}
