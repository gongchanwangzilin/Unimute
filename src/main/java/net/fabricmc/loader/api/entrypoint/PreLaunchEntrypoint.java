package net.fabricmc.loader.api.entrypoint;

/**
 * 预启动入口点（上游 fabric-loader 的 {@code net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint}）。
 *
 * <p>{@code javap} 原文只有一行：{@code public abstract void onPreLaunch();}。模组在
 * {@code fabric.mod.json} 的 {@code entrypoints.preLaunch} 里声明它，希望在游戏主类之前跑。
 *
 * <p>此前这个类型是运行期用 ASM 生成的；改成源码垫片之后，「我们宣布提供」与「真的有字节」
 * 是同一件事（{@code HostClassLoader} 的垫片前缀直接从编译产物取字节）。
 *
 * <p><b>已实现</b>：方法声明与调用路径（{@code EntrypointInvoker} 按 UMIR 的 {@code PRE_LAUNCH} 插槽反射调用）。
 * <b>未实现</b>：无。
 */
public interface PreLaunchEntrypoint {

    void onPreLaunch();
}
