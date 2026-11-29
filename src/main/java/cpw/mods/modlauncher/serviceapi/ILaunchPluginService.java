package cpw.mods.modlauncher.serviceapi;

import cpw.mods.modlauncher.api.NamedPath;
import java.net.URL;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/**
 * 上游 {@code modlauncher}（Forge 1.20.1 那一版）的 {@code ILaunchPluginService}，按**语料引用面**声明。
 *
 * <h2>对齐情况</h2>
 *
 * <p>语料里 {@code modernfix} 两件制品引用本接口的六个成员（{@code Object#getClass()} 那个引用不需要在这里
 * 声明，它是 {@code java.lang.Object} 的）：{@code initializeLaunch}、{@code addResources}、
 * {@code offerResource}、{@code name}、{@code getExtension}、{@code customAuditConsumer}。
 *
 * <p>上游接口还有的成员（例如字节变换那几步）**没有**在这里声明。理由：声明一个我们永远不会调的成员
 * 没有收益，而多声明一个我们答不了的成员只会让「接口面」看起来完整、实际不可用。
 *
 * <h2>我们不会执行它</h2>
 *
 * <p>关键事实：**收下注册不等于它会跑。** 本宿主没有 modlauncher 的 launch plugin 生命周期，模组通过
 * service 声明注册进来的 transformer 一个都不会被调用。这不是静默忽略——宿主侧的扫描把每个声明了
 * 本服务的制品记成能力缺口（我方债），启动摘要逐条打印，{@code --strict} 下中止。
 *
 * <p>模组实现本接口本身没有风险：它们的实现类会被正常加载，只是宿主不会去调它。
 */
public interface ILaunchPluginService {

    /** 上游的处理阶段：字节变换发生在主线之前还是之后。 */
    enum Phase {
        BEFORE,
        AFTER
    }

    String name();

    void initializeLaunch(ITransformerLoader transformerLoader, NamedPath[] specialPaths);

    void customAuditConsumer(String className, Consumer<String[]> auditHandler);

    void addResources(List<URL> resources);

    boolean offerResource(Path resourceRoot, String resource);

    Object getExtension();

    /**
     * 上游的 transformer 加载器：模组收到它之后用它取其它类的字节。
     *
     * <p>本宿主<b>不会</b>把任何实例交出去（没有 launch plugin 生命周期），这里只为类型存在而保留，
     * 方法声明同样只按语料需要——我们从不调用它。
     */
    interface ITransformerLoader {

        byte[] generateClass(String className, String internalName, byte[] original);
    }
}
