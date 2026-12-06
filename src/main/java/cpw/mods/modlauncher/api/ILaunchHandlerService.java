package cpw.mods.modlauncher.api;

import java.lang.ModuleLayer;

/**
 * 上游 {@code modlauncher} 的 {@code ILaunchHandlerService}（{@code javap -p} 原文四个成员：
 * {@code name()}、{@code configureTransformationClassLoader(ITransformingClassLoaderBuilder)}、
 * {@code launchService(String[], ModuleLayer)}、默认方法 {@code getPaths()}）。
 *
 * <p>本宿主不装载启动处理器：启动入口固定是我们的 {@code dev.unimute.boot.UnimuteEntry}，模组没有机会替换它。
 * 所以 {@code Environment#findLaunchHandler} 一律答空，而这条答复是事实——不是缺省值。
 *
 * <p>该类型仍然必须存在：{@code findLaunchHandler} 的返回类型与 {@code modlauncher} 的 SPI 文件
 * （{@code META-INF/services/cpw.mods.modlauncher.api.ILaunchHandlerService}）都按名字提到它，
 * 缺了这个类型，读那些文件的模组会拿到 {@code NoClassDefFoundError}。
 */
public interface ILaunchHandlerService {

    String name();

    void configureTransformationClassLoader(ITransformingClassLoaderBuilder builder);

    ServiceRunner launchService(String[] arguments, ModuleLayer gameLayer);

    /** 上游默认体给空数组：没有额外路径的处理器不必实现它。 */
    default NamedPath[] getPaths() {
        return new NamedPath[0];
    }
}
