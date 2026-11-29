package net.fabricmc.api;

/**
 * Fabric 服务端入口点接口（对标 Fabric Loader 0.15.x 的
 * {@code net.fabricmc.api.DedicatedServerModInitializer}）。
 *
 * <p>已实现：{@link #onInitializeServer()}。未实现成员：无。
 */
public interface DedicatedServerModInitializer {

    /** 专用服务端入口；上游只在物理服务端调用一次。 */
    void onInitializeServer();
}
