package org.spongepowered.asm.mixin.transformer.ext;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry}
 * 声明面：变换扩展的登记与派发面（语料 30 个制品经 {@code IMixinTransformer#getExtensions()} 拿到它）。
 *
 * <p>成员与上游同名：{@code isActive}、{@code preApply}、{@code postApply}、{@code export}。
 * 执行面（阶段机 + 目标类上下文）是能力缺口——我们的注入引擎不走这套扩展点，见 {@link Extensions} 类注释。
 */
public interface IExtensionRegistry {

    /** 上游: 这份扩展当前阶段是否 active。 */
    boolean isActive(IExtension extension, MixinEnvironment environment);

    /** 上游: 变换前派发。 */
    void preApply(ITargetClassContext context);

    /** 上游: 变换后派发。 */
    void postApply(ITargetClassContext context);

    /** 上游: 导出派发。 */
    void export(MixinEnvironment environment, String name, boolean force, ClassNode classNode);
}
