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

    /**
     * 注入。
     *
     * <p><b>第一句与上游逐字相同</b>：上游 {@code FluidTank#fill} 开头就是
     * {@code if (resource.isEmpty() || !isFluidValid(resource)) return FluidStack.EMPTY;}
     * ——**没有 {@code resource == null} 那一半**，传 null 在上游就是 NPE（模组传 null 是模组自己的 bug）。
     * 我们多写一个 null 守卫会让这条判据变成「替上游擦屁股」，也会把「模组写错了」悄悄吞掉。
     */
    @Override
    public int fill(FluidStack resource, FluidAction action) {
        return resource.isEmpty() || !isFluidValid(resource) || !acceptsSameFluid(resource) ? 0 : doFill(resource, action);
    }

    /** 罐里已有的流体与要灌的是同一种（空罐什么都收）。 */
    private boolean acceptsSameFluid(FluidStack resource) {
        return fluid.isEmpty() || fluid.isFluidEqual(resource);
    }

    private int doFill(FluidStack resource, FluidAction action) {
        int accepted = Math.max(0, Math.min(getSpace(), resource.getAmount()));
        if (action.execute() && accepted > 0) {
            fluid = fluid.isEmpty() ? new FluidStack(resource, accepted) : growFluid(accepted);
        }
        return accepted;
    }

    /** 罐里已经有这种流体：加量后返回它自己（空罐走另一条，不许在这里 new 一份）。 */
    private FluidStack growFluid(int accepted) {
        fluid.grow(accepted);
        return fluid;
    }

    /** 抽出指定流体（上游同样没有 null 那一半：{@code resource.isEmpty() || !resource.isFluidEqual(fluid)}）。 */
    @Override
    public FluidStack drain(FluidStack resource, FluidAction action) {
        return resource.isEmpty() || !resource.isFluidEqual(fluid)
                ? FluidStack.EMPTY
                : drain(resource.getAmount(), action);
    }

    @Override
    public FluidStack drain(int maxDrain, FluidAction action) {
        int drained = fluid.isEmpty() ? 0 : Math.max(0, Math.min(fluid.getAmount(), maxDrain));
        FluidStack result = drained == 0 ? FluidStack.EMPTY : new FluidStack(fluid, drained);
        if (action.execute() && drained > 0) {
            fluid.shrink(drained);
            fluid = fluid.isEmpty() ? FluidStack.EMPTY : fluid;
        }
        return result;
    }
}
