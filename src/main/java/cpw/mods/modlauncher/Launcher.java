package cpw.mods.modlauncher;

import cpw.mods.modlauncher.api.IModuleLayerManager;
import cpw.mods.modlauncher.api.TypesafeMap;
import java.util.Optional;

/**
 * 上游 {@code modlauncher} 的 {@code Launcher}。
 *
 * <h2>对齐情况（{@code javap -p} 原文五个公开成员）</h2>
 *
 * <p>{@code INSTANCE}、{@code main(String...)}、{@code blackboard()}、{@code environment()}、
 * {@code findLayerManager()}。这里声明其中四个：{@link #INSTANCE}、{@link #blackboard()}、
 * {@link #environment()}、{@link #findLayerManager()}。
 *
 * <p>{@code main(String...)} **不声明**：它的上游语义是「由 modlauncher 自己拉起整个游戏」，
 * 而本宿主的启动入口不是它（见唯一主导原则：启动入口必须是我们的）。声明一个空体会让调用方
 * 以为启动成功了，声明一个转发会把启动权交给上游——两条都比 {@code NoSuchMethodError} 更糟。
 *
 * <h2>黑板上放什么</h2>
 *
 * <p>{@link #blackboard()} 返回的是**真表**：模组（或我们的适配层）放进去的属性，经
 * {@link #environment()}{@code .getProperty(...)} 拿得回来。它不是空壳，也不预置任何我们编的值。
 *
 * <p>{@link #findLayerManager()} 返回空，因为本宿主没有 modlauncher 的四层模块体系：
 * 「没有这一层」是事实，不是缺省值。
 */
public final class Launcher {

    /** 上游的单例。上游该字段非 final，这里保持 final——没有任何调用方会写它，而写它本身就该失败。 */
    public static final Launcher INSTANCE = new Launcher();

    private final TypesafeMap blackboard = new TypesafeMap();

    private final Environment environment = new Environment(blackboard);

    private Launcher() {
    }

    /** 上游声明为 {@code final}：同一实例的同一张表。 */
    public final TypesafeMap blackboard() {
        return blackboard;
    }

    public Environment environment() {
        return environment;
    }

    /** 本宿主没有模块层，因此没有模块层管理器。 */
    public Optional<IModuleLayerManager> findLayerManager() {
        return Optional.empty();
    }
}
