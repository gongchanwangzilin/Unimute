package net.minecraftforge.fml;

/**
 * 模组容器（对标 Forge 1.20.1 的 {@code net.minecraftforge.fml.ModContainer} 的只读面）。
 *
 * <p>已实现：{@link #getModId()}。未实现的成员不在此声明——返回假值会让模组按错误状态分支，
 * 那比缺成员更难查。
 */
public interface ModContainer {

    /** 模组 id。 */
    String getModId();

    /**
     * 登记一个扩展点（上游 1.20.1 的 {@code registerExtensionPoint(Class<? extends IExtensionPoint<T>>, Supplier<T>)}）。
     *
     * <p>上游把它登记进当前容器；我们登记进进程级的 {@code dev.unimute.host.shims.ExtensionPoints}——
     * 同一个类型只允许登记一次，重复即抛（上游同样在容器内只允许一次）。
     * 取用接口目前没有调用方：我们是客户端加载器，还没有远端版本握手那一步。
     */
    default <T extends Record & IExtensionPoint<T>> void registerExtensionPoint(
            Class<? extends IExtensionPoint<T>> point, java.util.function.Supplier<T> extension) {
        dev.unimute.host.shims.ExtensionPoints.register(point, extension);
    }
}
