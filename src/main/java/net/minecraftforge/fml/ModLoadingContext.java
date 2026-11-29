package net.minecraftforge.fml;

import java.util.function.Supplier;

/**
 * 模组加载上下文（上游 1.20.1 fmlcore 的 {@code net.minecraftforge.fml.ModLoadingContext}，普通类）。
 *
 * <p>模组加载期最常碰的静态入口之一：{@code ModLoadingContext.get().getActiveContainer()}、
 * {@code ModLoadingContext.get().registerExtensionPoint(...)}。它答的必须是<b>当前正在初始化的那个模组</b>——
 * 我们的当前模组来自 {@code HostBridge.currentMod()}（入口点调用前后成对 enter/leave），
 * 不是写死一个 "unimute"：写死会让每个模组都从同一个容器里读同一个 id，配置文件名也就全撞在一起。
 *
 * <p><b>已实现</b>：{@code get()}、{@code getContainer()}、{@code getActiveContainer()}、
 * {@code getActiveNamespace()}、{@code registerExtensionPoint(Class, Supplier)}。
 *
 * <p><b>未实现</b>（上游有、我们没有，调用即 {@code NoSuchMethodError}，不返回假值）：
 * <ul>
 *   <li>{@code setActiveContainer(ModContainer)}：上游允许 FML 自己切换活动容器；我们按模组上下文自动切换，
 *       不接受模组改写它；</li>
 *   <li>{@code registerConfig(ModConfig.Type, IConfigSpec<?>[, String])}、{@code extension()}、
 *       {@code registerDisplayTest(...)}：前两项要 {@code ModConfig}/{@code IConfigSpec} 垫片与真正的配置落盘，
 *       第三项是联机版本协商。三项都记我方债。</li>
 * </ul>
 */
public class ModLoadingContext {

    private static final ModLoadingContext INSTANCE = new ModLoadingContext();

    /** 上游的静态入口：进程内只有一个。 */
    public static ModLoadingContext get() {
        return INSTANCE;
    }

    /** 当前容器（上游 {@code getContainer()} 是 {@code getActiveContainer()} 的别名）。 */
    public ModContainer getContainer() {
        return container();
    }

    /** 当前活动容器：答的是「此刻正在初始化的那个模组」。 */
    public ModContainer getActiveContainer() {
        return container();
    }

    /** 当前活动命名空间。 */
    public String getActiveNamespace() {
        return container().getNamespace();
    }

    /** 把扩展点登记进当前活动容器。 */
    public <T extends Record & IExtensionPoint<T>> void registerExtensionPoint(
            Class<? extends IExtensionPoint<T>> point, Supplier<T> extension) {
        container().registerExtensionPoint(point, extension);
    }

    private static ModContainer container() {
        return dev.unimute.host.shims.ForgeModContainers.current();
    }
}
