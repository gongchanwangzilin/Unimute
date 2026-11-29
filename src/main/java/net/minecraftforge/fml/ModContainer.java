package net.minecraftforge.fml;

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

    /** 上游抽象方法：这个容器是否持有某个模组实例。 */
    public abstract boolean matches(Object mod);

    /** 上游抽象方法：容器持有的模组实例。 */
    public abstract Object getMod();
}
