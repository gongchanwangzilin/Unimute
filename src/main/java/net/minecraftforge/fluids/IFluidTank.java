package net.minecraftforge.fluids;

import net.minecraftforge.fluids.capability.IFluidHandler;

/**
 * 一个能自己报「我是什么流体、还有多少、上限多少」的罐（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.fluids.IFluidTank}）。
 *
 * <p><b>上游版本与形状</b>（{@code javap -p -s} 原文）：{@code public interface net.minecraftforge.fluids.IFluidTank}
 * ——<b>没有 {@code extends}</b>，自己声明七个抽象方法：{@code getFluid()}、{@code getFluidAmount()}、
 * {@code getCapacity()}、{@code isFluidValid(FluidStack)}，以及
 * {@code fill(FluidStack, IFluidHandler$FluidAction)}、{@code drain(FluidStack, …)}、{@code drain(int, …)}。
 *
 * <p><b>本轮修正了一处类型层级</b>：此前本接口写成 {@code extends IFluidHandler}，而上游不是它的子接口。
 * 后果不是链接失败，而是**静默走错分支**——模组里 {@code if (x instanceof IFluidHandler)} 这类判定
 * 在我们这里对「只是个罐」的对象恒为真，在上游恒为假；两边行为不同，玩家看到的是「同一模组两份表现」。
 * 现在按上游把七个方法逐个声明，类型层级与上游一致。
 *
 * <p><b>没实现</b>：无（接口无方法体）。
 */
public interface IFluidTank {

    FluidStack getFluid();

    int getFluidAmount();

    int getCapacity();

    boolean isFluidValid(FluidStack stack);

    int fill(FluidStack resource, IFluidHandler.FluidAction action);

    FluidStack drain(FluidStack resource, IFluidHandler.FluidAction action);

    FluidStack drain(int maxDrain, IFluidHandler.FluidAction action);
}
