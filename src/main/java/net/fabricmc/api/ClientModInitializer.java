package net.fabricmc.api;

/**
 * Fabric 客户端入口点接口（对标 Fabric Loader 0.15.x 的 {@code net.fabricmc.api.ClientModInitializer}）。
 *
 * <p>已实现：{@link #onInitializeClient()}。未实现成员：无。
 */
public interface ClientModInitializer {

    /** 客户端入口；上游只在物理客户端调用一次。 */
    void onInitializeClient();
}
