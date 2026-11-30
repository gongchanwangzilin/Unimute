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
 * {@code getActiveNamespace()}、{@code registerExtensionPoint(Class, Supplier)}、
 * {@code registerConfig(Type, IConfigSpec)} 与 {@code registerConfig(Type, IConfigSpec, String)}（真登记进容器，
 * 配置落盘见 {@code ModConfig} 的债）、{@code registerDisplayTest} 四个重载（就是 {@code DisplayTest} 扩展点）。
 *
 * <p><b>未实现</b>（上游有、我们没有，调用即 {@code NoSuchMethodError}，不返回假值）：
 * <ul>
 *   <li>{@code setActiveContainer(ModContainer)}：上游允许 FML 自己切换活动容器；我们按模组上下文自动切换，
 *       不接受模组改写它（改写它等于让一个模组读到另一个模组的 id）；</li>
 *   <li>{@code extension()}：要 {@code ModContainer#getCustomExtension(...)} 与扩展点实例的类型信息，
 *       扩展点目前只记账不实例化。</li>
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

    /** 上游 {@code registerDisplayTest(DisplayTest)}：就是把 {@code DisplayTest} 当扩展点登记（上游实现同样三行）。 */
    public void registerDisplayTest(IExtensionPoint.DisplayTest test) {
        registerDisplayTest(() -> test);
    }

    /** 上游 {@code registerDisplayTest(Supplier<DisplayTest>)}。 */
    public void registerDisplayTest(Supplier<IExtensionPoint.DisplayTest> test) {
        registerExtensionPoint(IExtensionPoint.DisplayTest.class, test);
    }

    /** 上游 {@code registerDisplayTest(String, BiPredicate<String, Boolean>)}。 */
    public void registerDisplayTest(String version, java.util.function.BiPredicate<String, Boolean> test) {
        registerDisplayTest(new IExtensionPoint.DisplayTest(version, test));
    }

    /** 上游 {@code registerDisplayTest(Supplier<String>, BiPredicate<String, Boolean>)}。 */
    public void registerDisplayTest(Supplier<String> version,
            java.util.function.BiPredicate<String, Boolean> test) {
        registerDisplayTest(new IExtensionPoint.DisplayTest(version, test));
    }

    /**
     * 上游 {@code registerConfig(ModConfig.Type, IConfigSpec<?>)}：在当前活动容器上登记一个配置文件。
     *
     * <p>我们做的是**真登记**（{@code ModContainer#registerConfig} 记下类型、文件名、模组 id），
     * 没有做的是一件事：把 TOML 读进来、把 spec 应用上去、写完回盘。那条链属于配置落盘能力，现在没有，
     * 所以 {@code ModConfig#getSpec()/save()} 会明确抛，而不是返回一个「看起来已加载」的配置。
     */
    public void registerConfig(net.minecraftforge.fml.config.ModConfig.Type type,
            net.minecraftforge.fml.config.IConfigSpec<?> spec) {
        container().registerConfig(new net.minecraftforge.fml.config.ModConfig(type, spec, container()));
    }

    /** 上游 {@code registerConfig(Type, IConfigSpec<?>, String)}：文件名由模组给。 */
    public void registerConfig(net.minecraftforge.fml.config.ModConfig.Type type,
            net.minecraftforge.fml.config.IConfigSpec<?> spec, String fileName) {
        container().registerConfig(new net.minecraftforge.fml.config.ModConfig(type, spec, container(), fileName));
    }

    /**
     * 上游 {@code setActiveContainer(ModContainer)}：把「此刻正在初始化的模组」换成这一个。
     *
     * <p>上游的实现就是改一个静态字段；我们这边的「当前模组」由 {@code HostBridge} 按线程标着
     * （{@code enter}/{@code leave}），所以这里等价地进到那个模组的上下文。
     * 语义差别写清：上游是全局的，我们的是一条线程的——并行派发（{@code ParallelDispatchEvent}）
     * 下这反而更准，但模组若在 A 线程 set、再到 B 线程读 {@code getActiveNamespace()}，
     * 上游会读到刚设的那个、我们读到 B 线程自己的上下文。
     */
    public void setActiveContainer(ModContainer container) {
        dev.unimute.host.HostBridge.enter(container.getModId());
    }

    private static ModContainer container() {
        return dev.unimute.host.shims.ForgeModContainers.current();
    }
}
