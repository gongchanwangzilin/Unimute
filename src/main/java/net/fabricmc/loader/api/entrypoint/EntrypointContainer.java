package net.fabricmc.loader.api.entrypoint;

import net.fabricmc.loader.api.ModContainer;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code EntrypointContainer} 面（类型由我们提供）。
 *
 * <p>只提供形状：宿主没有通过加载器 API 暴露入口点容器（入口点由 {@code PendingEntrypoints} 的台账驱动），
 * 所以这个接口的存在是为了让引用了它的模组字节解析得到，而不是给它一个假的实现。
 */
public interface EntrypointContainer<T> {

    T getEntrypoint();

    ModContainer getProvider();

    default String getDefinition() {
        throw new UnsupportedOperationException("入口点定义串还没有承载");
    }
}
