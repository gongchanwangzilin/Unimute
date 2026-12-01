package net.minecraftforge.common.capabilities;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.ICapabilityProviderImpl}。
 *
 * <p>上游是包内可见的接口，只给 {@link CapabilityProvider} 用：它把「这是容器自己」与「这是别人给的提供者」
 * 分开——容器之间能比较兼容性，也能成批失效/复活。公开面照上游：不加成员，也不把它做成 public，
 * 否则模组会开始实现一个上游从没让他们实现的接口。
 *
 * <p>我们比上游少一个 {@code areCapsCompatible(CapabilityDispatcher)}：{@code CapabilityDispatcher} 是
 * 另一条线（能力登记与派发）的类型，这里还没有。这条差异由 {@code CapabilitySurfaceTest} 的白名单持有
 * （键是「名字 + 描述符」，能区分同名的两个重载），**不在注释里各记一份**——注释会漂，判据不会。
 * 那条线落地时把成员补上、把白名单那一条删掉。
 */
interface ICapabilityProviderImpl<B extends ICapabilityProviderImpl<B>> extends ICapabilityProvider {

    /** 两份容器承载的能力集合是否能互相替代（上游用于区块/实体的能力比对）。 */
    boolean areCapsCompatible(CapabilityProvider<B> other);

    /** 让所有承载的能力失效：之后 {@code getCapability} 一律给空，直到 {@link #reviveCaps()}。 */
    void invalidateCaps();

    /** 重新让能力可用（复制一份已失效容器的能力时用）。 */
    void reviveCaps();
}
