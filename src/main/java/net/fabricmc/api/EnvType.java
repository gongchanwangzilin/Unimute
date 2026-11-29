package net.fabricmc.api;

/**
 * 物理侧别（对标 Fabric Loader 0.15.x 的 {@code net.fabricmc.api.EnvType}）。
 *
 * <p>模组用它在运行期按侧别分支（{@code FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT}），
 * 所以常量的**名字与顺序**都要与上游一致：上游声明的顺序是 {@code CLIENT}、{@code SERVER}，
 * {@code ordinal()} 对模组可见。
 *
 * <p>已实现：两个常量。未实现成员：无。
 */
public enum EnvType {
    /** 带图形界面的客户端。 */
    CLIENT,
    /** 无图形界面的专用服务端。 */
    SERVER
}
