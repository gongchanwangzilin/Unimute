package net.minecraftforge.fml;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 模组容器。
 *
 * <p><b>上游 1.20.1（fmlcore-1.20.1-47.4.28）{@code javap} 原文：{@code public abstract class
 * net.minecraftforge.fml.ModContainer}——它是<b>抽象类</b>，不是接口。</b>这一点有后果、不是风格问题：
 * 模组字节码用 {@code invokevirtual} 拿 {@code getModId()}，而我们此前把它写成 {@code interface}，
 * 接口只能配 {@code invokeinterface}，两者在 JVM 里是不同指令——第一次调用就是
 * {@code IncompatibleClassChangeError}，而报错文本会指向调用它的模组。
 *
 * <p><b>已实现</b>（与上游同名同描述符）：{@link #getModId()}、{@link #getNamespace()}（上游都是
 * {@code public final}）、{@code registerExtensionPoint(Class, Supplier)}（登记进
 * {@code dev.unimute.host.shims.ExtensionPoints}，同一个容器的同一类型重复登记即抛），以及上游声明为抽象的
 * {@code matches(Object)}、{@code getMod()}——这两条由我们的具体容器实现，实现里是<b>抛</b>而不是编一个对象。
 *
 * <p><b>未实现</b>（上游有、我们没有，调用即 {@code NoSuchMethodError}，不返回假值）：
 * <ul>
 *   <li>{@code ModContainer(IModInfo)} 构造器、{@code getModInfo()}、{@code getCustomExtension(...)}——
 *       需要一个 {@code net.minecraftforge.forgespi.language.IModInfo} 垫片，而它的成员又牵出
 *       {@code VersionRange}（maven-artifact）与 {@code IModFileInfo}。这一族还没做，记我方债；</li>
 *   <li>{@code getCurrentState()}（{@code ModLoadingStage}）、{@code addConfig}/{@code dispatchConfigEvent}
 *       （{@code ModConfig}/{@code IConfigEvent}）：状态机与配置落盘都还没接；</li>
 *   <li>{@code buildTransitionHandler(...)}、{@code registerDisplayTest(...)}：FML 的内部调度与联机版本协商，
 *       我们不做服务端握手。</li>
 * </ul>
 */
public abstract class ModContainer {

    private final String modId;
    private final String namespace;
    private final List<net.minecraftforge.fml.config.ModConfig> configs = new ArrayList<>();
    /** 由 {@link #declareMetadata} 写入的显示名与版本；{@code null} 表示还没声明（不是「空元数据」）。 */
    private String declaredDisplayName;
    private String declaredVersion;
    /** 由 {@link #declareMetadata} 写入的依赖表；与显示名/版本同一时刻声明，之后只读。 */
    private java.util.List<net.minecraftforge.forgespi.language.IModInfo.ModVersion> declaredDependencies;

    /**
     * 我们自己的构造器。
     *
     * <p>上游的公开构造器只有 {@code ModContainer(IModInfo)} 一个（{@code javap} 原文），它是
     * {@code public} 的、供 FML 自己用；模组从不构造容器，只从 {@code ModLoadingContext#getActiveContainer()}
     * 取。我们还没有 {@code IModInfo} 垫片，所以按自有信息（id、命名空间）构造，并把这条差异写在这里。
     */
    protected ModContainer(String modId, String namespace) {
        this.modId = modId;
        this.namespace = namespace;
    }

    /** 模组 id（上游 {@code public final}）。 */
    public final String getModId() {
        return modId;
    }

    /** 资源命名空间（上游 {@code public final}）。 */
    public final String getNamespace() {
        return namespace;
    }

    /** 登记一个扩展点；上游登记进当前容器，我们按（模组 id, 类型）登记，同一个容器的同一类型重复登记即抛。 */
    public <T extends Record & IExtensionPoint<T>> void registerExtensionPoint(
            Class<? extends IExtensionPoint<T>> point, Supplier<T> extension) {
        dev.unimute.host.shims.ExtensionPoints.register(getModId(), point, extension);
    }

    /**
     * 登记这个模组的配置文件（上游 {@code addConfig(ModConfig)} 是包私有的，由 FML 在
     * {@code ModLoadingContext#registerConfig} 里调用；我们的 {@code registerConfig} 与它同包，所以直接用它）。
     *
     * <p>登记是**真记账**：类型、文件名、模组 id 都能从 {@link #getConfigs()} 读回。配置文件本身还没有落盘，
     * 这一点写在 {@code ModConfig} 的 javadoc 里。
     */
    public void registerConfig(net.minecraftforge.fml.config.ModConfig config) {
        configs.add(Objects.requireNonNull(config, "config"));
    }

    /** 本容器登记过的配置文件，按登记顺序。 */
    public java.util.List<net.minecraftforge.fml.config.ModConfig> getConfigs() {
        return List.copyOf(configs);
    }

    /**
     * 上游 {@code public IModInfo getModInfo()}：模组的元数据视图。
     *
     * <p>只答我们真有的四问（id、显示名、命名空间、版本），其余成员在 {@code ModInfoView} 里逐条抛并说明缺哪类元数据。
     * 元数据由打开模组加载器时按 UMIR 的 {@code mod.id / name / version} 声明一次（{@link #declareMetadata}）；
     * 没声明就来要，是「没有元数据」，不是「元数据为空」，所以这里抛而不是给一个默认版本。
     */
    public net.minecraftforge.forgespi.language.IModInfo getModInfo() {
        if (declaredVersion == null || declaredDisplayName == null) {
            throw new IllegalStateException("模组 " + getModId()
                    + " 的元数据还没有声明（declareMetadata 未调用），不返回一个编出来的版本");
        }
        return dev.unimute.host.shims.ForgeModContainers.info(
                getModId(), declaredDisplayName, getNamespace(), declaredVersion, declaredDependencies);
    }

    /**
     * 声明这个模组的显示名与版本：由打开模组加载器的那一处按 UMIR 元数据调用，只声明一次。
     *
     * <p>为什么在这里声明而不是从制品里随取随读：{@code IModInfo} 会被模组反复问（flywheel 用
     * {@code getVersion()} 比版本），读一次、存一次，答案在整次加载里稳定。
     */
    public void declareMetadata(String displayName, String version,
            java.util.List<net.minecraftforge.forgespi.language.IModInfo.ModVersion> dependencies) {
        if (declaredDisplayName != null || declaredVersion != null || declaredDependencies != null) {
            throw new IllegalStateException("模组 " + getModId() + " 的元数据已经声明过了，不覆盖");
        }
        if (version == null || version.isBlank()) {
            throw new IllegalArgumentException("模组 " + getModId()
                    + " 没有版本：无版本的容器会让模组读到假身份（getVersion 必须答得出真值）");
        }
        // displayName 缺省回落成 id：这不是编一个名字，是上游 mods.toml 的语义
        // （不写 displayName 时上游就用 modId 作为显示名），照抄而不是另立一套。
        this.declaredDisplayName = displayName == null || displayName.isBlank() ? getModId() : displayName;
        this.declaredVersion = version;
        // 依赖表是元数据的一部分：空表在这里表示「声明过、确实没有依赖」，不是「我们还没读」——
        // 所以它必须随元数据同一时刻写定，而不是查询时才去猜。
        this.declaredDependencies = java.util.List.copyOf(
                dependencies == null ? java.util.List.of() : dependencies);
    }

    /** 上游抽象方法：这个容器是否持有某个模组实例。 */
    public abstract boolean matches(Object mod);

    /** 上游抽象方法：容器持有的模组实例。 */
    public abstract Object getMod();
}
