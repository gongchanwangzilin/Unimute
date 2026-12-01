package org.spongepowered.asm.mixin.transformer;

import org.spongepowered.asm.mixin.transformer.ext.IExtensionRegistry;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.transformer.IMixinTransformer}
 * 声明面：mixin 变换器的入口（语料 30 个制品，多用于在 mixin 插件里判断「变换器是否已就绪」）。
 *
 * <p><b>已声明</b>：{@code getExtensions}（30 制品引用）。
 * <b>未声明</b>：{@code transformClassBytes}/{@code transformClass}/{@code audit}——
 * 它们就是「拿字节进去、换字节出来」的变换本体，属我们的注入引擎（{@code dev.unimute.inject/**}），
 * 垫片不复刻。
 *
 * <p>注意：{@code MixinEnvironment#getActiveTransformer()} 在我们这里返回 {@code null}（上游「未注册」那一态），
 * 所以模组通常**根本走不到**这个接口的实例上——这条差异写在 {@code MixinEnvironment} 的类注释里。
 */
public interface IMixinTransformer {

    /** 上游: 扩展登记表。 */
    IExtensionRegistry getExtensions();
}
