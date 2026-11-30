package org.spongepowered.asm.mixin.extensibility;

import java.util.Set;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.mixin.extensibility.IMixinConfig} 声明面。
 *
 * <p><b>已声明</b>：{@code getName}、{@code getPriority}、{@code isRequired}、{@code getMixinPackage}、
 * {@code getMixinConfigs}——都是「读配置」这一档，类型都是 {@code String}/{@code int}/{@code boolean}/{@code Set}。
 *
 * <p><b>未声明</b>：{@code getEnvironment}、{@code getPlugin}、{@code getSelectors} 等——要
 * {@code MixinEnvironment}/{@code SelectorProcessor} 这类我们还没作答的类型。不声明意味着链接期报错，不是假值。
 */
public interface IMixinConfig {

    /** 上游: 配置名（{@code mixins.xxx.json}）。 */
    String getName();

    /** 上游: 优先级（1000 为默认）。 */
    int getPriority();

    /** 上游: 这份配置是否 required。 */
    boolean isRequired();

    /** 上游: mixin 包前缀。 */
    String getMixinPackage();

    /** 上游: 这份配置里声明的 mixin 类名集合。 */
    Set<String> getMixinConfigs();
}
