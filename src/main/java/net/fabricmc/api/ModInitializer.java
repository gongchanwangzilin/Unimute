package net.fabricmc.api;

/**
 * Fabric 入口点接口（对标 Fabric Loader 0.15.x 的 {@code net.fabricmc.api.ModInitializer}）。
 *
 * <p>为什么由我们提供：Fabric 模组的类头写着 {@code implements net.fabricmc.api.ModInitializer}，
 * 定义那个类就要解析这个接口。上游 loader 的 jar 不进运行期 classpath（唯一主导原则），所以这份类型
 * 由宿主实现，并只由宿主加载器 define——同一个类名两份定义会让 {@code instanceof} 当场失效。
 *
 * <p>已实现：{@link #onInitialize()}。未实现成员：无（上游该接口只有这一个方法）。
 */
public interface ModInitializer {

    /** 模组入口；上游在主初始化阶段调用一次。 */
    void onInitialize();
}
