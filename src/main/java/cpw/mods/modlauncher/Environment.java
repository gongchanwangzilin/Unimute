package cpw.mods.modlauncher;

import cpw.mods.modlauncher.api.ILaunchHandlerService;
import cpw.mods.modlauncher.api.IModuleLayerManager;
import cpw.mods.modlauncher.api.INameMappingService;
import cpw.mods.modlauncher.api.TypesafeMap;
import cpw.mods.modlauncher.serviceapi.ILaunchPluginService;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 上游 {@code modlauncher} 的 {@code Environment}（{@code javap -p} 原文：{@code implements IEnvironment}，
 * 成员 {@code getProperty}、{@code computePropertyIfAbsent}、{@code findLaunchPlugin}、{@code findLaunchHandler}、
 * {@code findModuleLayerManager}、{@code findNameMapping}）。
 *
 * <p>属性表是真的：{@link #getProperty}/{@link #computePropertyIfAbsent} 读写 {@link Launcher#blackboard()}
 * 那张 {@link TypesafeMap}，模组放进去的属性拿得回来。
 *
 * <p>四个 {@code find*} 都答空，而且都是事实而不是缺省值：
 * {@code findLaunchPlugin} 答空是因为本宿主不装载 launch plugin（没有 modlauncher 的生命周期，一个也没有是真答案）；
 * {@code findLaunchHandler} 答空是因为启动入口固定是我们的（模组换不了它）；
 * {@code findModuleLayerManager} 答空是因为没有模块层（见 {@link IModuleLayerManager}）；
 * {@code findNameMapping} 答空是因为映射不走 modlauncher 的服务发现，走我们自己的投影链路。
 */
public final class Environment {

    private final TypesafeMap blackboard;

    Environment(TypesafeMap blackboard) {
        this.blackboard = blackboard;
    }

    public <T> Optional<T> getProperty(TypesafeMap.Key<T> key) {
        return blackboard.get(key);
    }

    public <T> T computePropertyIfAbsent(TypesafeMap.Key<T> key,
            Function<? super TypesafeMap.Key<T>, ? extends T> supplier) {
        return blackboard.computeIfAbsent(key, supplier);
    }

    /** 本宿主不装载 launch plugin：一个也没有是事实。 */
    public Optional<ILaunchPluginService> findLaunchPlugin(String name) {
        return Optional.empty();
    }

    /** 启动入口固定是我们的，模组换不了它：没有可返回的处理器。 */
    public Optional<ILaunchHandlerService> findLaunchHandler(String name) {
        return Optional.empty();
    }

    /** 本宿主没有模块层。 */
    public Optional<IModuleLayerManager> findModuleLayerManager() {
        return Optional.empty();
    }

    /** 映射不在 modlauncher 的服务发现里，在我们自己的投影链路上。 */
    public Optional<BiFunction<INameMappingService.Domain, String, String>> findNameMapping(String name) {
        return Optional.empty();
    }
}
