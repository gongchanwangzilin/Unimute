package net.minecraftforge.api.distmarker;

/**
 * 侧别枚举（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.api.distmarker.Dist}）。
 *
 * <p>它是<b>真枚举</b>，不是常量类：模组的字节码里会出现 {@code Dist.CLIENT} 的 {@code GETSTATIC}、
 * {@code Dist.values()}、{@code values()[Dist.CLIENT.ordinal()]} 这些形态，也会在 {@code switch} 上用它
 * （枚举 switch 走 {@code switchMap}）。做成普通类或接口会在链接期或 switch 处炸开。
 *
 * <p>常量的声明顺序与上游一致（{@code CLIENT} 在前），因为 {@code ordinal()} 会被模组直接比较；
 * 顺序错了，所有按序号分支的代码都会走错分支——而这种错误在日志里完全看不出来。
 */
public enum Dist {
    /** 客户端。 */
    CLIENT,
    /** 专用服务端。 */
    DEDICATED_SERVER;

    /** 上游的实例方法：这个常量是不是客户端侧。 */
    public boolean isClient() {
        return this == CLIENT;
    }

    /** 上游的实例方法：这个常量是不是专用服务端侧。 */
    public boolean isDedicatedServer() {
        return this == DEDICATED_SERVER;
    }
}
