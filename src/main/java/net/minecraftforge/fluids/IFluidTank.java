package net.minecraftforge.fluids;

import net.minecraftforge.fluids.capability.IFluidHandler;

/**
 * 一个能自己报「我是什么流体、还有多少、上限多少」的罐（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fluids.IFluidTank}）。
 *
 * <p>上游是 {@link IFluidHandler} 的子接口，只把「第 0 号罐」的三个读数提成无参形式。
 * {@code FluidTank} 实现它，模组也常把它当成「一个罐」的形参类型。
 */
public interface IFluidTank extends IFluidHandler {

    /** 当前流体。 */
    FluidStack getFluid();

    /** 当前量。 */
    int getFluidAmount();

    /** 容量。 */
    int getCapacity();
}
