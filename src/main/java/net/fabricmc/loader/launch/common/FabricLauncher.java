package net.fabricmc.loader.launch.common;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.util.Collection;
import net.fabricmc.api.EnvType;

/**
 * 上游 {@code fabric-loader 0.15.11} 的 {@code net.fabricmc.loader.launch.common.FabricLauncher}，
 * 上游自己标了 {@code @Deprecated}（内部 API），但**旧模组仍在引用**（语料里 trinkets 直接调
 * {@code FabricLauncherBase.getLauncher()}），所以类型与成员必须存在且形态一致。
 *
 * <p><b>依据</b>：{@code fabric-loader-0.15.11.jar} 的 {@code javap -p -s}——八个抽象方法，
 * 顺序为 {@code propose}、{@code getEnvironmentType}、{@code isClassLoaded}、
 * {@code getResourceAsStream}、{@code getTargetClassLoader}、{@code getClassByteArray}、
 * {@code isDevelopment}、{@code getLoadTimeDependencies}；无常量、无默认方法。
 *
 * <p>实现情况：本接口只有声明；实现见 {@link FabricLauncherBase}，逐成员的实际能力写在那个类上。
 */
@Deprecated
public interface FabricLauncher {

    /** 把一份 URL 加进运行期类路径。 */
    void propose(URL url);

    /** 物理侧别。 */
    EnvType getEnvironmentType();

    /** 某个类是否已经被启动器加载过。 */
    boolean isClassLoaded(String name);

    /** 按路径取资源流。 */
    InputStream getResourceAsStream(String name);

    /** 加载模组与游戏的那个类加载器。 */
    ClassLoader getTargetClassLoader();

    /** 取一个类的字节；{@code runTransformers} 决定是否过注入变换。 */
    byte[] getClassByteArray(String name, boolean runTransformers) throws IOException;

    /** 是否是开发环境。 */
    boolean isDevelopment();

    /** 加载期依赖的全部 URL。 */
    Collection<URL> getLoadTimeDependencies();
}
