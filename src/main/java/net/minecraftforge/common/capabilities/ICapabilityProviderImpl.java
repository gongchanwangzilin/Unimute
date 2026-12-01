package net.minecraftforge.common.capabilities;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.ICapabilityProviderImpl}。
 *
 * <p>上游是包内可见的接口，只给 {@link CapabilityProvider} 用：它把「这是容器自己」与「这是别人给的提供者」
 * 分开——容器之间能比较兼容性，也能成批失效/复活。公开面照上游：不加成员，也不把它做成 public，
 * 否则模组会开始实现一个上游从没让他们实现的接口。
 *
 * <p>它的实现方 {@link CapabilityProvider} 有一处与上游不同、必须知道：**收集是首次使用时做的，
 * 不在构造器里**（构造期做会把每次 {@code new ItemStack} 变成一次总线派发，且监听者再 new 就递归）。
 * 所以「刚构造完、还没查过」的容器是空集合，第一次 {@code getCapability} 才把能力装进来。
 *
 * <p>与上游的差异还有一处：上游还有 {@code areCapsCompatible(CapabilityDispatcher)} 这个重载，
 * 而 {@code CapabilityDispatcher} 是另一条线（能力登记与派发）的类型，这里还没有；所以只保留
 * {@code areCapsCompatible(CapabilityProvider)}。等那条线落地时两处要合并成一份判据，不许并存两份。
 */
interface ICapabilityProviderImpl<B extends ICapabilityProviderImpl<B>> extends ICapabilityProvider {

    /** 两份容器承载的能力集合是否能互相替代（上游用于区块/实体的能力比对）。 */
    boolean areCapsCompatible(CapabilityProvider<B> other);

    /** 让所有承载的能力失效：之后 {@code getCapability} 一律给空，直到 {@link #reviveCaps()}。 */
    void invalidateCaps();

    /** 重新让能力可用（复制一份已失效容器的能力时用）。 */
    void reviveCaps();
}
