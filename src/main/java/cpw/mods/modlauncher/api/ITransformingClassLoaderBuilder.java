package cpw.mods.modlauncher.api;

import java.net.URL;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.function.Function;

/**
 * 上游 {@code modlauncher} 的 {@code ITransformingClassLoaderBuilder}（{@code javap -p} 原文三个成员：
 * {@code addTransformationPath(Path)}、{@code setClassBytesLocator(Function)}、
 * {@code setResourceEnumeratorLocator(Function)}）。
 *
 * <p>它是 {@link ILaunchHandlerService#configureTransformationClassLoader} 的形参类型。本宿主自己装配类加载器
 * （{@code host/**} 的 {@code HostClassLoader}），不经过 modlauncher 的构建器，所以这个类型只作为形态存在：
 * 没有实现类，也没有调用方。声明它不是为了提供能力，而是为了 {@code ILaunchHandlerService} 能按上游形态存在。
 */
public interface ITransformingClassLoaderBuilder {

    void addTransformationPath(Path path);

    void setClassBytesLocator(Function<String, java.util.Optional<URL>> classBytesLocator);

    void setResourceEnumeratorLocator(Function<String, Enumeration<URL>> resourceEnumeratorLocator);
}
