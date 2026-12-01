package net.minecraftforge.fml.loading;

import dev.unimute.host.FabricModIndex;
import dev.unimute.host.shims.LoaderIdentity;
import java.nio.file.Path;
import net.minecraftforge.api.distmarker.Dist;

/**
 * Forge 加载器的静态问答面（对标 {@code net.minecraftforge:fmlloader:1.20.1-47.4.28} 里同名类；
 * 上游这些全是「读一个静态字段」的 getter，用 {@code javap -p -c} 逐条核过）。
 *
 * <p><b>已实现</b>：{@link #getDist()}、{@link #getNaming()}、{@link #isProduction()}、
 * {@link #isSecureJarEnabled()}、{@link #getGamePath()}、{@link #versionInfo()}、{@link #getLoadingModList()}。
 *
 * <p><b>未实现</b>（参数或返回类型在我们运行期不存在，按「宁可不声明」处理）：{@code onInitialLoad}、
 * {@code setupLaunchHandler}、{@code beginModScan}、{@code completeScan}、{@code getCoreModProvider}、
 * {@code getLanguageLoadingProvider}、{@code getModDiscoverer}、{@code getLaunchHandler}、
 * {@code addAccessTransformer}、{@code beforeStart}、{@code getNameFunction}、{@code getLauncherInfo}、
 * {@code modLauncherModList}、{@code launcherHandlerName}、{@code getGameLayer}——它们的签名里带
 * {@code cpw.mods.modlauncher.**}、{@code java.lang.ModuleLayer}、moddiscovery 的扫描器这类我们运行期
 * 根本没有的类型。声明它们等于制造「看着链接得上、其实 NoSuchMethodError」的假面。
 *
 * <p><b>三个身份答案的依据</b>：
 * <ol>
 *   <li>{@link #getDist()}：我们当前只拉起客户端（宿主没有 dedicated server 启动路），答 {@link Dist#CLIENT}。
 *       接上服务端启动那一天，这里必须改成按启动目标作答，不许留成常量——答错侧别会让模组在服务端执行客户端逻辑。</li>
 *   <li>{@link #getNaming()}：上游答的是**运行期实际生效的命名空间**。我们运行期的类与成员名是
 *       intermediary（模组字节码在加载期被投影到这一套名字），所以答 {@code "intermediary"}。
 *       答 {@code "srg"}/{@code "official"} 会让按命名分支的模组去查一套我们这里不存在的名字。</li>
 *   <li>{@link #isProduction()}：玩家运行期，答 {@code true}（模板里 {@code FMLEnvironment.production}
 *       还额外认 {@code -Dproduction}，见 {@link FMLEnvironment}）。</li>
 * </ol>
 *
 * <p>{@link #getGamePath()} 直接问宿主的启动目录（{@link FabricModIndex#gameDir()}）——启动目录在这个
 * 运行期只有一处来源，这里不缓存第二份。
 */
public final class FMLLoader {

    /**
     * 早期窗口每次 tick 调一次的回调（上游是 public static 字段，由窗口实现挂上去）。
     * 我们没有早期窗口，这个字段仍然是**可写的**：上游写它的地方是窗口实现，读它的是没人——
     * 但模组里偶见直接调 {@code FMLLoader.progressWindowTick.run()} 的写法，所以默认给一个空实现，
     * 不让它成为第二个 NPE 源。
     */
    public static Runnable progressWindowTick = () -> {};

    /** 运行期命名空间：模组字节码被投影到的名字（见类 javadoc 第 2 条）。 */
    private static final String NAMING = "intermediary";

    /**
     * {@code D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json} 的
     * {@code data.MCP_VERSION.client}。只用于显示（崩溃报告头），不参与判断。
     */
    private static final String MCP_VERSION = "20230612.114412";

    private FMLLoader() {}

    /** 侧别：当前宿主只拉客户端。 */
    public static Dist getDist() {
        return Dist.CLIENT;
    }

    /** 运行期命名空间（{@code intermediary}，见类 javadoc）。 */
    public static String getNaming() {
        return NAMING;
    }

    /** 玩家运行期恒 {@code true}。 */
    public static boolean isProduction() {
        return true;
    }

    /** 上游这个方法体就是 {@code return true}（字节码 {@code iconst_1; ireturn}），我们照抄。 */
    public static boolean isSecureJarEnabled() {
        return true;
    }

    /** 启动目录（宿主的 {@code --gameDir}）。宿主没记录时抛，不猜一个默认目录。 */
    public static Path getGamePath() {
        return FabricModIndex.gameDir();
    }

    /**
     * 版本三元组：{@code minecraft}/{@code forge} 取 {@code contracts/version-identity.json}，
     * {@code mcpVersion} 取上面那份版本 json 的声明（见 {@link #MCP_VERSION}）。
     */
    public static VersionInfo versionInfo() {
        return new VersionInfo(
                LoaderIdentity.versionOf("forge"),
                LoaderIdentity.minecraft(),
                MCP_VERSION,
                "net.minecraftforge");
    }

    /** 本次运行的模组清单（我们自己的 {@link LoadingModList}，与宿主装配的是同一张表）。 */
    public static LoadingModList getLoadingModList() {
        return LoadingModList.get();
    }
}
