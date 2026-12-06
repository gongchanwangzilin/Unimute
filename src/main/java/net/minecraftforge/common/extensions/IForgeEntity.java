package net.minecraftforge.common.extensions;

/**
 * 实体侧 Forge 钩子（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.extensions.IForgeEntity}）。
 *
 * <p><b>为什么这个接口必须存在，而成员只声明一部分</b>：模组按<b>接收者的静态类型</b>发
 * {@code invokevirtual}，JVM 再沿父类解析到 interface default——{@code entity.getStepHeight()} 这类调用
 * 只有在「{@code Entity} 真的 implements {@code IForgeEntity}」时才解析得到。所以接口本身是必需的，
 * 而 {@code forge-interface-injection.tsv} 里已经有 {@code class_1297 → IForgeEntity} 这一行，
 * 接口一出现那条注入就生效，**不需要改那张表**。
 *
 * <p><b>只声明能答真值的成员</b>（上游本接口有 30 余个成员）。原因不是懒：上游的抽象成员
 * （{@code canUpdate}、{@code captureDrops}、{@code getPersistentData}、{@code getFluidTypeHeight} …）
 * 全部<b>由 Forge 给 {@code Entity} 打的补丁字段/方法托底</b>。我们这边没有那些补丁成员，
 * 若照抄成 abstract，interface injection 之后原版类并不会多出实现——
 * 调用点会拿到 {@code AbstractMethodError}，而那是一条没有码、无法归因的崩溃。
 * 所以这里只放<b>default</b> 成员：能真算的真算，算不了的带码抛。
 *
 * <p><b>上游版本与形状</b>：{@code javap -p -s -c} 原文。
 * <ul>
 *   <li>{@code shouldRiderSit(): Z}——上游字节码就是 {@code iconst_1; ireturn}，恒真；</li>
 *   <li>{@code getStepHeight(): F}——上游先取 {@code Entity#getStepHeightForge()}（补丁成员），
 *       再对 {@code LivingEntity} 叠加 {@code ForgeMod.STEP_HEIGHT_ADDITION} 属性；</li>
 *   <li>{@code canSwimInFluidType(FluidType): Z}——上游 {@code type.canSwim(self())}；</li>
 *   <li>{@code isInFluidType(FluidType): Z}——上游 {@code getFluidTypeHeight(type) > 0}；
 *       {@code isInFluidType(FluidState): Z}——上游 {@code isInFluidType(state.getFluidType())}。</li>
 * </ul>
 *
 * <p><b>没实现的三条，缺什么一目了然</b>（调用即抛 {@code SHIM_MEMBER_UNIMPLEMENTED}，不返回假值）：
 * <ol>
 *   <li>{@code getStepHeight} 要 {@code ForgeMod.STEP_HEIGHT_ADDITION}（{@code common/**}，L5e）
 *       与 {@code Entity#getStepHeightForge} 补丁成员；</li>
 *   <li>{@code canSwimInFluidType} 要 {@code FluidType#canSwim(Entity)}，我们的 {@code FluidType} 还没有；</li>
 *   <li>{@code isInFluidType} 要 {@code Entity#getFluidTypeHeight(FluidType)} 补丁成员与
 *       {@code FluidState#getFluidType()}。</li>
 * </ol>
 * 这三条依赖一到它们就能改真实现，届时只需删掉对应方法的抛出体。
 */
public interface IForgeEntity {

    /** 乘客坐上去的姿势（上游恒 {@code true}：1.20.1 里这个钩子就是给模组覆写的「假默认」）。 */
    default boolean shouldRiderSit() {
        return true;
    }

    /**
     * <b>未实现</b>：要 {@code ForgeMod.STEP_HEIGHT_ADDITION} 与 {@code Entity#getStepHeightForge}。
     *
     * <p>返回一个常数（例如 0.6F）比抛更糟：模组会按错的台阶高度决定「能不能走上去」，
     * 玩家看到的是「卡在台阶上」，日志里什么都没有。
     */
    default float getStepHeight() {
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED + ": IForgeEntity#getStepHeight —— 缺 "
                        + "ForgeMod.STEP_HEIGHT_ADDITION（common/**，L5e）与 Entity#getStepHeightForge 补丁成员");
    }

    /** <b>未实现</b>：要 {@code FluidType#canSwim(Entity)}，当前 {@code FluidType} 没有这个成员。 */
    default boolean canSwimInFluidType(net.minecraftforge.fluids.FluidType type) {
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED + ": IForgeEntity#canSwimInFluidType —— 缺 "
                        + "FluidType#canSwim(Entity)");
    }

    /** <b>未实现</b>：要 {@code Entity#getFluidTypeHeight(FluidType)} 补丁成员（上游实现是 {@code > 0}）。 */
    default boolean isInFluidType(net.minecraftforge.fluids.FluidType type) {
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED + ": IForgeEntity#isInFluidType(FluidType) —— 缺 "
                        + "Entity#getFluidTypeHeight(FluidType) 补丁成员");
    }

    /** <b>未实现</b>：上游 {@code isInFluidType(state.getFluidType())}；{@code FluidState#getFluidType()} 同缺。 */
    default boolean isInFluidType(net.minecraft.class_3610 state) {
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED + ": IForgeEntity#isInFluidType(FluidState) —— 缺 "
                        + "FluidState#getFluidType() 与 Entity#getFluidTypeHeight(FluidType)");
    }
}
