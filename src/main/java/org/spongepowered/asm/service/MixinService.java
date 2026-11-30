package org.spongepowered.asm.service;

/**
 * 机械移植自 Mixin 0.8.5 的 {@code org.spongepowered.asm.service.MixinService} 中模组会问的一面
 * （语料 28 个制品，用来拿服务句柄做日志与属性）。
 *
 * <p><b>为什么 {@code getService()} 抛而不是返回一个空实现</b>：上游它返回当前 {@code IMixinService}
 * （服务发现挑出来的那一个）。我们没有这套服务发现——我们的注入引擎不是 mixin service。
 * 返回一个字段全空的假服务，会让模组读到「版本空、类没有」这些**假事实**并据此分支；
 * 抛 {@link UnsupportedOperationException} 则是明确的能力缺口（我方债），日志里一眼能看出是我们的问题。
 *
 * <p>{@code getGlobalPropertyService()} 同理。
 */
public final class MixinService {

    private MixinService() {
    }

    /** 上游: 当前 mixin 服务。未实现——见类注释。 */
    public static IMixinService getService() {
        throw new UnsupportedOperationException("unimute 垫片未实现 MixinService#getService："
                + "上游返回服务发现挑出来的 IMixinService；我们没有这套服务发现（我们的注入引擎不走 mixin service）。"
                + "这是加载器的能力缺口（我方债），不是模组写错");
    }

    /** 上游: 全局属性服务。未实现——见类注释。 */
    public static IGlobalPropertyService getGlobalPropertyService() {
        throw new UnsupportedOperationException("unimute 垫片未实现 MixinService#getGlobalPropertyService："
                + "我们没有 mixin 的全局属性服务（我们的注入引擎不走 mixin service）。这是加载器的能力缺口（我方债）");
    }
}
