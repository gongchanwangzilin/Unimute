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
 *   <li>{@code getCurrentState()}（{@code ModLoadingStage}）与阶段转换（{@code buildTransitionHandler}）：
 *       我们的阶段机还没接，声明了只能返回假阶段；</li>
 *   <li>{@code registerDisplayTest(...)}：FML 的内部联机版本协商，我们不做服务端握手。</li>
 * </ul>
 *
 * <p><b>配置面</b>：{@link #addConfig(net.minecraftforge.fml.config.ModConfig)} 与
 * {@link #dispatchConfigEvent(net.minecraftforge.fml.config.IConfigEvent)} 已按上游字节码实现
 * （按类型记账；事件派发到事件总线）。配置文件的落盘（{@code ModConfig#save}）仍未承载。
 */
public abstract class ModContainer {

    private final String modId;
    private final String namespace;
    /**
     * 已登记的配置文件，按<b>类型</b>索引（上游 {@code javap -p} 原文：字段
     * {@code protected final EnumMap<ModConfig.Type, ModConfig> configs}，{@code addConfig} 的字节码就是
     * {@code configs.put(config.getType(), config)}）。同类型重复登记在语义上是替换，不是追加：
     * 一个模组同一类型只能有一份配置文件，两份并存会让 {@code getConfigData} 读到先来的那一份。
     */
    private final java.util.EnumMap<net.minecraftforge.fml.config.ModConfig.Type,
            net.minecraftforge.fml.config.ModConfig> configs =
            new java.util.EnumMap<>(net.minecraftforge.fml.config.ModConfig.Type.class);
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
     * 登记这个模组的配置文件（我们自己的入口；{@code ModLoadingContext#registerConfig} 调它）。
     *
     * <p>委托给上游的同名成员 {@link #addConfig(net.minecraftforge.fml.config.ModConfig)}：
     * 同一件事只有一份实现，否则「类型 → 配置」这条判据会在两条路上分叉。
     */
    public void registerConfig(net.minecraftforge.fml.config.ModConfig config) {
        addConfig(config);
    }

    /**
     * 上游 {@code public void addConfig(ModConfig)}：按类型收下配置文件。
     *
     * <p>上游字节码原样：{@code configs.put(config.getType(), config)}——是<b>按类型替换</b>，
     * 不是往列表里追加。配置真正的加载由 FML 的配置跟踪器在阶段转换时做；这里只记账，
     * 但记的是真账（类型、文件名、模组 id 都能从 {@link #getConfigs()} 读回）。
     */
    public void addConfig(net.minecraftforge.fml.config.ModConfig config) {
        configs.put(Objects.requireNonNull(config, "config").getType(), config);
    }

    /** 本容器登记过的配置文件，按类型枚举序（不是登记序：同类型只有一份）。 */
    public java.util.List<net.minecraftforge.fml.config.ModConfig> getConfigs() {
        return List.copyOf(configs.values());
    }

    /**
     * 上游 {@code public void dispatchConfigEvent(IConfigEvent)}：把一条配置生命周期事件交给订阅者。
     *
     * <p>上游字节码是 {@code configHandler.ifPresent(handler -> handler.accept(event))}；那个 handler 由
     * FML 的配置管线注册，效果就是把 {@code ModConfigEvent.Loading/Reloading/Unloading} 送到模组事件总线。
     * 我们的 handler 就是总线本身（{@code ForgeEventBus}），所以这里直接派发——PuzzlesLib 一类
     * 「自己造事件再分发」的模组据此才能让它自己的 {@code @SubscribeEvent} 订阅者收到事件，
     * 而空实现会让这些订阅者永远不运行（静默少做）。
     *
     * <p>上游的 {@code IConfigEvent} 实现都是 {@code ModConfigEvent} 的子类（也就都是 {@code Event}）；
     * 传进来的不是 {@code Event} 时抛而不是吞掉——那种对象我们没有办法派发。
     */
    public void dispatchConfigEvent(net.minecraftforge.fml.config.IConfigEvent event) {
        Objects.requireNonNull(event, "event");
        if (!(event instanceof net.minecraftforge.eventbus.api.Event busEvent)) {
            throw new IllegalArgumentException("配置事件不是 Event，无法派发到事件总线: "
                    + event.getClass().getName() + "（上游的 IConfigEvent 实现都是 ModConfigEvent 的子类）");
        }
        dev.unimute.host.shims.ForgeEventBus.INSTANCE.post(busEvent);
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
