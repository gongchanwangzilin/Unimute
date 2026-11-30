package org.spongepowered.asm.mixin.transformer.ext;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.MixinEnvironment;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.transformer.ext.IExtension} 声明面：
 * mixin 变换的扩展点（模组可以挂一个，在类被变换前后插手）。语料 30 个制品引用这个类型。
 *
 * <p>成员与上游逐字一致：{@code checkActive}、{@code preApply}、{@code postApply}、{@code export}
 * （还有 {@code getExtensions} 在 {@link IExtensionRegistry} 上）。
 *
 * <p><b>能力缺口要写清</b>：我们的注入引擎（{@code dev.unimute.inject/**}）不走这套扩展点——
 * 模组实现的扩展**能链接、能被登记，但不会被调用**。这不是链接问题而是功能缺口，登记在
 * {@link Extensions#getActiveExtensions()} 的回读面上（谁被登记、谁没被调用，两边都看得见）。
 */
public interface IExtension {

    /** 上游: 这一阶段要不要处理这个类。 */
    boolean checkActive(MixinEnvironment environment);

    /** 上游: 类变换前的预处理。 */
    void preApply(ITargetClassContext context);

    /** 上游: 类变换后的后处理。 */
    void postApply(ITargetClassContext context);

    /** 上游: 要不要把这个类导出到磁盘（调试用）。 */
    boolean export(MixinEnvironment environment, String name, boolean force, ClassNode classNode);
}
