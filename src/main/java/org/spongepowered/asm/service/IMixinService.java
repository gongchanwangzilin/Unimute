package org.spongepowered.asm.service;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.service.IMixinService} 声明面（语料 28 个制品）。
 *
 * <p><b>已声明</b>：{@code getName}、{@code getVersion}、{@code getSideName}——模组问得最多的三项身份。
 * <b>未声明</b>：{@code getPlatformAgents}、{@code getResourceProvider}、{@code getClassBytecode}、
 * {@code getClassProvider}、{@code beginPhase}…——那是 mixin 服务发现的整套宿主抽象，我们不复刻。
 *
 * <p>注意：我们**没有**实现类——{@code MixinService#getService()} 抛（见其类注释），所以这个接口
 * 在当前实现下只用于链接（模组 import 它做字段/形参类型）。
 */
public interface IMixinService {

    /** 上游: 服务名（例如 {@code "MixinService"}）。 */
    String getName();

    /** 上游: 服务版本。 */
    String getVersion();

    /** 上游: 当前侧的名字（{@code "CLIENT"} / {@code "SERVER"}）。 */
    String getSideName();
}
