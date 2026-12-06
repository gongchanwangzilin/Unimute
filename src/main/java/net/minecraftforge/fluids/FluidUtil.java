package net.minecraftforge.fluids;

import java.util.Optional;
import net.minecraft.class_1268;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_2350;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler.FluidAction;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.items.IItemHandler;

/**
 * 流体搬运工具（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.fluids.FluidUtil}）。
 *
 * <p><b>上游版本与形状</b>：{@code javap -p -s} 原文，16 个 public static 成员，逐个在本类里按同描述符声明。
 *
 * <h2>实现了哪些（真语义，按 {@code javap -c} 逐条搬）</h2>
 *
 * <ul>
 *   <li>{@link #tryFluidTransfer(IFluidHandler, IFluidHandler, int, boolean)}：先向源 {@code drain(SIMULATE)}
 *       探能抽多少，抽得到才转；</li>
 *   <li>{@link #tryFluidTransfer(IFluidHandler, IFluidHandler, FluidStack, boolean)}：同上，但先按
 *       {@code fluidStack.isFluidEqual(r drained)} 筛一遍「要的正是这种流体」；</li>
 *   <li>{@code tryFluidTransfer_Internal}：向目标 {@code fill(SIMULATE)} 得到可接受量；
 *       {@code <= 0} 直接回 {@code EMPTY}；{@code doTransfer} 时对源 {@code drain(EXECUTE)}，
 *       非空再向目标 {@code fill(EXECUTE)} 并把<b>实际</b>接受量写回返回值。这三条是整族搬运的核心，
 *       语义错一处就会「抽走了却没灌进去」——所以按字节码的分支顺序写，不做「等价简化」。</li>
 * </ul>
 *
 * <h2>没实现哪些，以及为什么（B 栏：声明即抛，带码 + 缺的能力名）</h2>
 *
 * <p>其余 13 个成员都要<b>物品/方块的能力派发</b>：{@code ItemStack#getCapability(ForgeCapabilities.FLUID_HANDLER_ITEM)}
 * 与 {@code Level#getBlockEntity(pos).getCapability(ForgeCapabilities.FLUID_HANDLER, side)}。
 * 那两样分别归 L5e（{@code common/capabilities/ForgeCapabilities}）与 L4（能力派发的补丁面），
 * 本轮都还没有。所以这些成员<b>存在、可链接、调用即抛</b>
 * {@code SHIM_MEMBER_UNIMPLEMENTED: FluidUtil#<名>（缺 ForgeCapabilities / 物品能力派发）}，
 * 不返回 {@code LazyOptional.empty()}、不返回 {@code FluidActionResult.FAILURE}——
 * 那两种「假成功/假失败」会让模组把「我们没做到」当成「这个物品没有流体能力」，
 * 于是静默换一条路走，而日志里什么都没有。
 */
public final class FluidUtil {

    /** 所有 B 栏成员共用的缺能力名：两处依赖一起说清，读的人不用去翻别处。 */
    private static final String CAPABILITY_ABSENT =
            "缺 ForgeCapabilities 与物品/方块能力派发（common/capabilities 归 L5e、能力补丁面归 L4）";

    private FluidUtil() {
    }

    /**
     * 把 {@code fluidSource} 里的流体搬进 {@code fluidDestination}。
     *
     * @return 实际搬走的那一份（{@code SIMULATE} 时是「将要搬走」的那一份）；搬不动为 {@link FluidStack#EMPTY}
     */
    public static FluidStack tryFluidTransfer(IFluidHandler fluidDestination, IFluidHandler fluidSource,
            int maxAmount, boolean doTransfer) {
        FluidStack drainable = fluidSource.drain(maxAmount, FluidAction.SIMULATE);
        return drainable.isEmpty()
                ? FluidStack.EMPTY
                : tryFluidTransfer_Internal(fluidDestination, fluidSource, drainable, doTransfer);
    }

    /**
     * 搬指定流体：源里抽出来的必须与 {@code fluidStack} 是同一种，否则不搬。
     *
     * @return 同 {@link #tryFluidTransfer(IFluidHandler, IFluidHandler, int, boolean)}
     */
    public static FluidStack tryFluidTransfer(IFluidHandler fluidDestination, IFluidHandler fluidSource,
            FluidStack fluidStack, boolean doTransfer) {
        FluidStack drainable = fluidSource.drain(fluidStack, FluidAction.SIMULATE);
        return drainable.isEmpty() || !fluidStack.isFluidEqual(drainable)
                ? FluidStack.EMPTY
                : tryFluidTransfer_Internal(fluidDestination, fluidSource, drainable, doTransfer);
    }

    /** 上游同名私有入口，分支顺序照 {@code javap -c}：可接受量为 0 直接回空，不做任何 drain。 */
    private static FluidStack tryFluidTransfer_Internal(IFluidHandler fluidDestination, IFluidHandler fluidSource,
            FluidStack drainable, boolean doTransfer) {
        int fillableAmount = fluidDestination.fill(drainable, FluidAction.SIMULATE);
        if (fillableAmount <= 0) {
            return FluidStack.EMPTY;
        }
        drainable.setAmount(fillableAmount);
        if (!doTransfer) {
            return drainable;
        }
        FluidStack drained = fluidSource.drain(drainable, FluidAction.EXECUTE);
        if (!drained.isEmpty()) {
            drained.setAmount(fluidDestination.fill(drained, FluidAction.EXECUTE));
            return drained;
        }
        return FluidStack.EMPTY;
    }

    /** <b>未实现</b>：要先按方块位置取流体能力。 */
    public static boolean interactWithFluidHandler(class_1657 player, class_1268 hand, class_1937 level,
            class_2338 pos, class_2350 direction) {
        throw unimplemented("interactWithFluidHandler(Player,InteractionHand,Level,BlockPos,Direction)");
    }

    /** <b>未实现</b>：要按手上的物品取流体能力。 */
    public static boolean interactWithFluidHandler(class_1657 player, class_1268 hand, IFluidHandler handler) {
        throw unimplemented("interactWithFluidHandler(Player,InteractionHand,IFluidHandler)");
    }

    /** <b>未实现</b>：要取物品的 {@code IFluidHandlerItem}。 */
    public static FluidActionResult tryFillContainer(class_1799 container, IFluidHandler fluidSource, int maxAmount,
            class_1657 player, boolean doDrain) {
        throw unimplemented("tryFillContainer");
    }

    /** <b>未实现</b>：同上。 */
    public static FluidActionResult tryEmptyContainer(class_1799 container, IFluidHandler fluidSource, int maxAmount,
            class_1657 player, boolean doDrain) {
        throw unimplemented("tryEmptyContainer");
    }

    /** <b>未实现</b>：同上，且还要往 {@code IItemHandler} 里放回容器。 */
    public static FluidActionResult tryFillContainerAndStow(class_1799 container, IFluidHandler fluidSource,
            IItemHandler inventory, int maxAmount, class_1657 player, boolean doDrain) {
        throw unimplemented("tryFillContainerAndStow");
    }

    /** <b>未实现</b>：同上。 */
    public static FluidActionResult tryEmptyContainerAndStow(class_1799 container, IFluidHandler fluidSource,
            IItemHandler inventory, int maxAmount, class_1657 player, boolean doDrain) {
        throw unimplemented("tryEmptyContainerAndStow");
    }

    /** <b>未实现</b>：要取物品的流体能力（{@code FLUID_HANDLER_ITEM}）。 */
    public static LazyOptional<IFluidHandlerItem> getFluidHandler(class_1799 itemStack) {
        throw unimplemented("getFluidHandler(ItemStack)");
    }

    /** <b>未实现</b>：要取方块实体的流体能力（{@code FLUID_HANDLER}）。 */
    public static LazyOptional<IFluidHandler> getFluidHandler(class_1937 level, class_2338 pos,
            class_2350 direction) {
        throw unimplemented("getFluidHandler(Level,BlockPos,Direction)");
    }

    /** <b>未实现</b>：要取物品的流体能力。 */
    public static Optional<FluidStack> getFluidContained(class_1799 itemStack) {
        throw unimplemented("getFluidContained");
    }

    /** <b>未实现</b>：要按方块位置取流体能力，且会真的改世界。 */
    public static FluidActionResult tryPickUpFluid(class_1799 emptyContainer, class_1657 player, class_1937 level,
            class_2338 pos, class_2350 direction) {
        throw unimplemented("tryPickUpFluid");
    }

    /** <b>未实现</b>：要取物品的流体能力，并把流体放进世界。 */
    public static FluidActionResult tryPlaceFluid(class_1657 player, class_1937 level, class_1268 hand,
            class_2338 pos, class_1799 container, FluidStack fluidStack) {
        throw unimplemented("tryPlaceFluid(Player,Level,InteractionHand,BlockPos,ItemStack,FluidStack)");
    }

    /** <b>未实现</b>：同上的「直接给一个处理器」版本，仍要改世界。 */
    public static boolean tryPlaceFluid(class_1657 player, class_1937 level, class_1268 hand, class_2338 pos,
            IFluidHandler handler, FluidStack fluidStack) {
        throw unimplemented("tryPlaceFluid(Player,Level,InteractionHand,BlockPos,IFluidHandler,FluidStack)");
    }

    /** <b>未实现</b>：要按方块状态判断「放流体前该不该先破坏这个方块」。 */
    public static void destroyBlockOnFluidPlacement(class_1937 level, class_2338 pos) {
        throw unimplemented("destroyBlockOnFluidPlacement");
    }

    /** <b>未实现</b>：要按流体查「装满它的桶」这件物品（注册表 + 物品面）。 */
    public static class_1799 getFilledBucket(FluidStack fluidStack) {
        throw unimplemented("getFilledBucket");
    }

    private static UnsupportedOperationException unimplemented(String member) {
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED + ": FluidUtil#" + member + " —— "
                        + CAPABILITY_ABSENT);
    }
}
