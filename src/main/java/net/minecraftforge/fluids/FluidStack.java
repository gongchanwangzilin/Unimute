package net.minecraftforge.fluids;

import java.util.Objects;
import net.minecraft.class_2487;
import net.minecraft.class_3611;

/**
 * 一罐流体：流体类型 + 数量 + 可选 NBT（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fluids.FluidStack}）。
 *
 * <p><b>{@link #EMPTY} 必须是唯一的一份实例</b>：模组会拿 {@code stack == FluidStack.EMPTY} 做判断
 * （排查时逐个 grep 过 create 那 42 处 {@code isEmpty} 调用，相当一部分是这个用法），
 * 每次 {@code new} 出来的「空栈」在身份比较下都是「非空」——那会让模组走错分支，而日志里一切正常。
 * 与 {@code CallbackInfo} 不能返回假值是同一族：**身份本身就是语义**。
 *
 * <p><b>实现范围</b>（按 create 的引用面排序：{@code isEmpty}/{@code getFluid}/{@code getAmount}/{@code EMPTY}/
 * {@code <init>}/{@code copy}/{@code setAmount}/{@code isFluidEqual}/{@code shrink}/{@code getOrCreateTag}）：
 * 构造器三个重载、数量增减、相等判断、NBT 读写、复制。
 *
 * <p><b>没实现的</b>：{@code CODEC}、{@code writeToPacket}/{@code readFromPacket}、{@code getDisplayName}/
 * {@code getTranslationKey}、{@code getChildTag} 系列——它们要么要 Codec 基础设施、要么要网络缓冲区的读写链，
 * 我们两者都没有。这些成员不声明（调用得到 {@code NoSuchMethodError}），而不是返回一个空对象冒充。
 *
 * <p><b>可变性与 EMPTY</b>：上游 {@code EMPTY} 就是一份普通的可变实例，我们照抄——不在这里额外禁止
 * {@code EMPTY.setAmount(...)}。给上游没有的保护，等于把「模组写错了」变成「我们悄悄吞掉」。
 */
public class FluidStack {

    /** 那一份空栈：身份比较的落点，见类注释。 */
    public static final FluidStack EMPTY = new FluidStack((class_3611) null, 0);

    /** 1.20.1 的流体体积单位：一桶。上游同名常量。 */
    public static final int BUCKET_VOLUME = 1000;

    private class_3611 fluid;

    private int amount;

    private class_2487 tag;

    public FluidStack(class_3611 fluid, int amount) {
        this.fluid = fluid;
        this.amount = amount;
    }

    public FluidStack(class_3611 fluid, int amount, class_2487 tag) {
        this(fluid, amount);
        this.tag = tag;
        updateEmpty();
    }

    /** 复制一份、改数量：上游有这个重载，模组用它做 {@code new FluidStack(stack, n)}。 */
    public FluidStack(FluidStack other, int amount) {
        Objects.requireNonNull(other, "other");
        this.fluid = other.fluid;
        this.amount = amount;
        this.tag = other.tag == null ? null : other.tag.method_10553();
        updateEmpty();
    }

    private FluidStack() {}

    /** 空栈之后 {@link #isEmpty()} 必须为真：真值只在这一处算，别处不许各判一遍。 */
    private void updateEmpty() {
        if (fluid == null || amount <= 0) {
            amount = 0;
        }
    }

    /** 流体（上游这个是 {@code final}，模组子类不许改语义）。 */
    public final class_3611 getFluid() {
        return fluid;
    }

    /** 同一件事的直白名字（上游为区分「扩展流体」保留了它）。 */
    public class_3611 getRawFluid() {
        return fluid;
    }

    /** 空栈：没有流体或数量为 0。 */
    public boolean isEmpty() {
        return fluid == null || amount <= 0;
    }

    public int getAmount() {
        return amount;
    }

    /** 改数量：0 或负数即变回空栈，与 {@link #isEmpty()} 同一份判据。 */
    public void setAmount(int amount) {
        this.amount = amount;
        updateEmpty();
    }

    /** 加量。 */
    public void grow(int amount) {
        setAmount(this.amount + amount);
    }

    /** 减量；减到 0 以下按 0 算（上游同）。 */
    public void shrink(int amount) {
        setAmount(this.amount - amount);
    }

    public boolean hasTag() {
        return tag != null;
    }

    public class_2487 getTag() {
        return tag;
    }

    /** 取 NBT，没有就造一个挂上：模组往里塞自己数据的标准写法。 */
    public class_2487 getOrCreateTag() {
        if (tag == null) {
            tag = new class_2487();
        }
        return tag;
    }

    /** 深拷贝；空栈直接返回 {@link #EMPTY}（身份仍然是那一份）。 */
    public FluidStack copy() {
        if (isEmpty()) {
            return EMPTY;
        }
        return new FluidStack(this, amount);
    }

    /** 同一种流体（不看数量与 NBT）。 */
    public boolean isFluidEqual(FluidStack other) {
        return other != null && fluid == other.fluid;
    }

    /** 同一种流体、同数量、同 NBT。 */
    public boolean isFluidStackIdentical(FluidStack other) {
        if (!isFluidEqual(other) || amount != other.amount) {
            return false;
        }
        if (tag == null) {
            return other.tag == null;
        }
        return tag.equals(other.tag);
    }

    @Override
    public String toString() {
        return isEmpty() ? "FluidStack:EMPTY" : (fluid == null ? "null" : fluid.toString()) + " x " + amount;
    }
}
