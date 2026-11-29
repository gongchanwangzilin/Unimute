package net.minecraftforge.fluids.capability.templates;

import java.util.Objects;
import java.util.function.Predicate;
import net.minecraft.class_2487;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidTank;
import net.minecraftforge.fluids.capability.IFluidHandler;

/**
 * 单罐流体容器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fluids.capability.templates.FluidTank}）。
 *
 * <p>上游 javap 原文：{@code implements IFluidHandler, IFluidTank}，字段
 * {@code protected Predicate<FluidStack> validator}、{@code protected FluidStack fluid}、
 * {@code protected int capacity}，两个构造器 {@code (int)}、{@code (int, Predicate<FluidStack>)}。
 * create 侧引用 34 次（{@code drain}5 {@code getCapacity}5 {@code getFluid}5 {@code fill}4 …），
 * 是模组最常见的「我自己有一个罐」写法。
 *
 * <p><b>fill/drain 的语义按上游</b>：容量满、流体不符、validator 拒绝都返回 {@link FluidStack#EMPTY}；
 * {@link FluidAction#SIMULATE} 只算不动。
 *
 * <p><b>NBT 读写未实现</b>：{@code readFromNBT}/{@code writeToNBT} 要按流体名去注册表里取回
 * {@code Fluid} 实例，我们没有那条注册表查询链。按既定口径**抛**并给码，不返回「看着合理」的空罐——
 * 空罐会让存档里的流体静默消失，那比一次响亮的失败贵得多。
 */
public class FluidTank implements IFluidHandler, IFluidTank {

    /** 「这个罐不写 NBT」的码：与 {@code UI_BUTTON_*} 同族，只是属流体面。 */
    public static final String NBT_UNSUPPORTED = "FLUID_TANK_NBT_UNSUPPORTED";

    protected Predicate<FluidStack> validator;

    protected FluidStack fluid = FluidStack.EMPTY;

    protected int capacity;

    public FluidTank(int capacity) {
        this(capacity, stack -> true);
    }

    public FluidTank(int capacity, Predicate<FluidStack> validator) {
        this.capacity = capacity;
        this.validator = Objects.requireNonNull(validator, "validator");
    }

    /** 改容量，返回自身（上游链式）。 */
    public FluidTank setCapacity(int capacity) {
        this.capacity = capacity;
        return this;
    }

    /** 换接受判据，返回自身。 */
    public FluidTank setValidator(Predicate<FluidStack> validator) {
        this.validator = Objects.requireNonNull(validator, "validator");
        return this;
    }

    /** 不带罐号的接受判据（{@link IFluidHandler#isFluidValid(int, FluidStack)} 走这里）。 */
    public boolean isFluidValid(FluidStack stack) {
        return validator.test(stack);
    }

    @Override
    public int getCapacity() {
        return capacity;
    }

    @Override
    public FluidStack getFluid() {
        return fluid;
    }

    @Override
    public int getFluidAmount() {
        return fluid.getAmount();
    }

    /** 还能装多少。 */
    public int getSpace() {
        return Math.max(0, capacity - fluid.getAmount());
    }

    /**
     * 直接设定罐里的流体（上游同名成员）。
     *
     * <p>超过容量时按容量截断——上游也是这个行为：罐是物理约束，不是建议。
     */
    public FluidTank setFluid(FluidStack stack) {
        FluidStack next = stack == null ? FluidStack.EMPTY : stack.copy();
        if (next.getAmount() > capacity) {
            next.setAmount(capacity);
        }
        this.fluid = next;
        return this;
    }

    /**
     * 读 NBT。
     *
     * @throws UnsupportedOperationException 我们没有「按流体名回注册表取 Fluid」那条链（{@link #NBT_UNSUPPORTED}）
     */
    public FluidTank readFromNBT(class_2487 nbt) {
        throw new UnsupportedOperationException(NBT_UNSUPPORTED + ": " + getClass().getName()
                + " 不读存档里的流体——本加载器没有「流体名 → Fluid 实例」的注册表查询链；"
                + "返回一个空罐会让存档里的流体静默消失，所以这里拒绝");
    }

    /**
     * 写 NBT。
     *
     * @throws UnsupportedOperationException 同 {@link #readFromNBT(class_2487)}
     */
    public class_2487 writeToNBT(class_2487 nbt) {
        throw new UnsupportedOperationException(NBT_UNSUPPORTED + ": " + getClass().getName()
                + " 不写存档里的流体——同上，缺的是注册表查询链，不是这个罐的实现");
    }

    @Override
    public int getTanks() {
        return 1;
    }

    @Override
    public FluidStack getFluidInTank(int tank) {
        return tank == 0 ? fluid : FluidStack.EMPTY;
    }

    @Override
    public int getTankCapacity(int tank) {
        return capacity;
    }

    @Override
    public boolean isFluidValid(int tank, FluidStack stack) {
        return tank == 0 && isFluidValid(stack);
    }

    @Override
    public int fill(FluidStack resource, FluidAction action) {
        if (resource == null || resource.isEmpty() || !isFluidValid(resource)) {
            return 0;
        }
        if (!fluid.isEmpty() && !fluid.isFluidEqual(resource)) {
            return 0;
        }
        int accepted = Math.min(getSpace(), resource.getAmount());
        if (accepted <= 0) {
            return 0;
        }
        if (action.execute()) {
            if (fluid.isEmpty()) {
                fluid = new FluidStack(resource, accepted);
            } else {
                fluid.grow(accepted);
            }
        }
        return accepted;
    }

    @Override
    public FluidStack drain(FluidStack resource, FluidAction action) {
        if (resource == null || resource.isEmpty() || !resource.isFluidEqual(fluid)) {
            return FluidStack.EMPTY;
        }
        return drain(resource.getAmount(), action);
    }

    @Override
    public FluidStack drain(int maxDrain, FluidAction action) {
        if (maxDrain <= 0 || fluid.isEmpty()) {
            return FluidStack.EMPTY;
        }
        int drained = Math.min(fluid.getAmount(), maxDrain);
        FluidStack result = new FluidStack(fluid, drained);
        if (action.execute()) {
            fluid.shrink(drained);
            if (fluid.isEmpty()) {
                fluid = FluidStack.EMPTY;
            }
        }
        return result;
    }
}
