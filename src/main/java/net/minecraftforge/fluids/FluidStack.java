package net.minecraftforge.fluids;

import java.util.Objects;
import java.util.Optional;
import net.minecraft.class_1799;
import net.minecraft.class_2487;
import net.minecraft.class_2520;
import net.minecraft.class_2540;
import net.minecraft.class_2561;
import net.minecraft.class_2960;
import net.minecraft.class_3611;
import net.minecraft.class_3612;
import net.minecraftforge.registries.ForgeRegistries;

/**
 * 一罐流体：流体类型 + 数量 + 可选 NBT（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fluids.FluidStack}，源文件
 * {@code MCForge-1.20.1/src/main/java/net/minecraftforge/fluids/FluidStack.java} 逐条移植）。
 *
 * <p><b>相等性是「流体 + NBT」，不是「流体 + 数量 + NBT」</b>：{@link #equals} 与
 * {@link #isFluidEqual(FluidStack)} 同一判据，数量不参与；要连数量一起比用
 * {@link #isFluidStackIdentical(FluidStack)}。上游把 {@code equals}/{@code hashCode} 都写成 {@code final}，
 * 我们照抄——模组里 {@code HashMap<FluidStack, ?>} 的语义就压在这两条上。
 *
 * <p><b>{@link #EMPTY} 必须是唯一的一份实例</b>：模组会拿 {@code stack == FluidStack.EMPTY} 做判断，
 * 每次 {@code new} 出来的「空栈」在身份比较下都是「非空」。上游的 {@code EMPTY} 是
 * {@code new FluidStack(Fluids.EMPTY, 0)}，我们同样用 {@code class_3612.field_15906}（{@code Fluids.EMPTY}）
 * ——所以 {@code getFluid()} 永远不会是 {@code null}，模组写的 {@code stack.getFluid() == Fluids.EMPTY} 能对上。
 *
 * <p><b>与上游的字段差异（唯一一处）</b>：上游存的是 {@code Holder.Reference<Fluid> fluidDelegate}
 * （注册表句柄），我们存的是 {@code class_3611 fluid} 实体引用。上游的 {@code getFluid()}/
 * {@code getRawFluid()} 都经这个 holder 取值，两者在「同一个流体对象」这一层等价；我们不做 holder 的原因
 * 是宿主侧的注册表视图（{@code ForgeRegistries.FLUIDS}）按值反查键，没有 holder 这一层，
 * 为了 holder 而编一个假的引用比直接用实体引用更容易出错。其余字段（{@code isEmpty} 缓存、
 * {@code amount}、{@code tag}）与上游同名同义。
 *
 * <p><b>实现范围</b>：构造器三个重载（含注册校验与 NBT 拷贝）、{@code updateEmpty} 缓存、
 * 数量增减、NBT 读写（含 {@code getChildTag} 一族）、相等判断三档、{@code copy}、
 * {@code loadFluidStackFromNBT}/{@code writeToNBT}、{@code hashCode}/{@code equals}。
 *
 * <p><b>没实现的（调用即抛，不返回假值）</b>：
 * <ul>
 *   <li>{@code CODEC}：缺 {@code com.mojang.serialization}（运行期类路径里没有这个库），字段无法声明；</li>
 *   <li>{@code writeToPacket}/{@code readFromPacket}：上游走 {@code FriendlyByteBuf#writeRegistryId}
 *       ——那是 Forge 注入到原版缓冲区上的方法，我们的 {@code class_2540} 没有；自己编一种线格式会让
 *       两端读到的注册号对不上，而这是**静默的数据错**，所以拒绝；</li>
 *   <li>{@code getDisplayName}/{@code getTranslationKey}：上游走
 *       {@code fluid.getFluidType().getDescription(this)}；{@code getFluidType} 是 Forge 注入到原版
 *       {@code Fluid} 上的方法，我们的 {@code class_3611} 没有，{@link FluidType} 也没有
 *       {@code getDescription(FluidStack)} 重载。硬凑一个翻译键会把模组自己设的
 *       {@code descriptionId} 盖掉，显示成错误的流体名——那是静默的错，不是少一个功能；</li>
 *   <li>{@code isFluidEqual(ItemStack)}：上游走 {@code FluidUtil.getFluidContained(ItemStack)}，
 *       需要 {@code ItemStack} 上的 capability 查询；我们的 {@code class_1799} 没有能力注册表，
 *       恒返回 {@code false} 会让「桶里的流体和罐里的相同」判成不同。</li>
 * </ul>
 */
public class FluidStack {

    /** 那一份空栈：身份比较的落点，见类注释。 */
    public static final FluidStack EMPTY = new FluidStack(class_3612.field_15906, 0);

    /** 上游同名缓存的空判据：只由 {@link #updateEmpty()} 写，读的一律走 {@link #isEmpty()}。 */
    private boolean isEmpty;

    private int amount;

    private class_2487 tag;

    /** 流体实例（上游这里是 {@code Holder.Reference<Fluid>}，见类注释）。 */
    private class_3611 fluid;

    public FluidStack(class_3611 fluid, int amount) {
        if (fluid == null) {
            throw new IllegalArgumentException("Cannot create a fluidstack from a null fluid");
        }
        if (fluid != class_3612.field_15906 && !ForgeRegistries.FLUIDS.containsValue(fluid)) {
            throw new IllegalArgumentException(
                    "Cannot create a fluidstack from an unregistered fluid: " + fluid.getClass().getName());
        }
        this.fluid = fluid;
        this.amount = amount;
        updateEmpty();
    }

    /** 同上游：先按「流体 + 数量」建栈，再把 NBT **拷贝**一份挂上（不是引用，改入参不会改到这罐）。 */
    public FluidStack(class_3611 fluid, int amount, class_2487 nbt) {
        this(fluid, amount);
        Optional.ofNullable(nbt).ifPresent(present -> this.tag = present.method_10553());
    }

    /** 同上游：{@code new FluidStack(stack, n)} 保留流体与 NBT、换数量。 */
    public FluidStack(FluidStack stack, int amount) {
        this(stack.getFluid(), amount, stack.tag);
    }

    /**
     * 从 NBT 读回一罐流体（上游 {@code loadFluidStackFromNBT}，逐条同语义）。
     *
     * <p>四种「读不出来」在上游都回 {@link #EMPTY}：没有 NBT、没有 {@code FluidName} 字符串、
     * 流体名查不到、{@code Amount} 缺失（读成 0）。这里照抄——它们都是**数据里的缺席**，
     * 不是我们的视野缺口；只有注册表本身取不到时才带码抛（{@code ForgeRegistries} 那条路径的口径）。
     */
    public static FluidStack loadFluidStackFromNBT(class_2487 nbt) {
        return Optional.ofNullable(nbt)
                .filter(present -> present.method_10573("FluidName", class_2520.field_33258))
                .map(present -> new class_2960(present.method_10558("FluidName")))
                .map(ForgeRegistries.FLUIDS::getValue)
                .map(class_3611.class::cast)
                .map(fluid -> new FluidStack(fluid, nbt.method_10550("Amount"), tagOf(nbt)))
                .orElse(EMPTY);
    }

    /** {@code Tag} 键存在且是 compound 时取出它，否则给 {@code null}（上游的 {@code if (contains(..., TAG_COMPOUND))}）。 */
    private static class_2487 tagOf(class_2487 nbt) {
        return nbt.method_10573("Tag", class_2520.field_33260) ? nbt.method_10562("Tag") : null;
    }

    /** 写回 NBT（上游 {@code writeToNBT}，键名 {@code FluidName}/{@code Amount}/{@code Tag} 一个不差）。 */
    public class_2487 writeToNBT(class_2487 nbt) {
        String fluidName = Optional.ofNullable(ForgeRegistries.FLUIDS.getKey(getFluid()))
                .map(class_2960::toString)
                .orElseThrow(() -> new IllegalStateException(
                        "FLUID_REGISTRY_KEY_ABSENT: 流体 " + fluid.getClass().getName()
                                + " 不在 minecraft:fluid 注册表里，写不出 FluidName"));
        nbt.method_10582("FluidName", fluidName);
        nbt.method_10569("Amount", amount);
        Optional.ofNullable(tag).ifPresent(present -> nbt.method_10566("Tag", present));
        return nbt;
    }

    /**
     * <b>未实现，调用即抛</b>：上游写 {@code buf.writeRegistryId(ForgeRegistries.FLUIDS, getFluid())}，
     * 那是 Forge 注入到原版 {@code class_2540} 上的方法，我们没有；自编线格式会让收发两端读到的注册号不同。
     */
    public void writeToPacket(class_2540 buf) {
        throw new UnsupportedOperationException(
                "FLUID_STACK_PACKET_UNSUPPORTED: FluidStack#writeToPacket —— 上游依赖 Forge 注入的 "
                        + "FriendlyByteBuf#writeRegistryId，本宿主的 class_2540 没有该方法；"
                        + "自编注册号线格式会让两端读到的流体号不一致，因此拒绝而不是猜");
    }

    /** <b>未实现，调用即抛</b>：与 {@link #writeToPacket(class_2540)} 同一条链的另一半。 */
    public static FluidStack readFromPacket(class_2540 buf) {
        throw new UnsupportedOperationException(
                "FLUID_STACK_PACKET_UNSUPPORTED: FluidStack#readFromPacket —— 上游依赖 Forge 注入的 "
                        + "FriendlyByteBuf#readRegistryId，本宿主的 class_2540 没有该方法；"
                        + "与 writeToPacket 同一原因，成对拒绝");
    }

    /** 流体；空栈给 {@code Fluids.EMPTY}（上游 {@code isEmpty ? Fluids.EMPTY : fluidDelegate.get()}）。 */
    public final class_3611 getFluid() {
        return isEmpty ? class_3612.field_15906 : fluid;
    }

    /** 同一件事的直白名字（上游为区分「扩展流体」保留它，返回同样是被解析出来的实例）。 */
    public final class_3611 getRawFluid() {
        return fluid;
    }

    /** 空栈：流体是 {@code Fluids.EMPTY} 或数量为 0。 */
    public boolean isEmpty() {
        return isEmpty;
    }

    /** 重算 {@link #isEmpty}：上游把它写成 {@code protected}，子类可以改判据，所以这里不能私有化。 */
    protected void updateEmpty() {
        isEmpty = getRawFluid() == class_3612.field_15906 || amount <= 0;
    }

    /** 数量；上游对空栈一律报 0（缓存里的 {@code amount} 可能还是旧值）。 */
    public int getAmount() {
        return isEmpty ? 0 : amount;
    }

    /**
     * 改数量。
     *
     * @throws IllegalStateException 对 {@link #EMPTY}（{@code Fluids.EMPTY}）改数量——上游同。
     *         注意判据是「流体是不是 EMPTY」，不是 {@link #isEmpty()}：一罐被抽空的清水仍然可以再加满。
     */
    public void setAmount(int amount) {
        if (getRawFluid() == class_3612.field_15906) {
            throw new IllegalStateException("Can't modify the empty stack.");
        }
        this.amount = amount;
        updateEmpty();
    }

    public void grow(int amount) {
        setAmount(this.amount + amount);
    }

    public void shrink(int amount) {
        setAmount(this.amount - amount);
    }

    public boolean hasTag() {
        return tag != null;
    }

    public class_2487 getTag() {
        return tag;
    }

    /**
     * 直接换 NBT（上游同名）。
     *
     * @throws IllegalStateException 对空栈换 NBT——上游同（空栈是共享单例，给它挂 NBT 会漏到所有空栈上）
     */
    public void setTag(class_2487 tag) {
        if (getRawFluid() == class_3612.field_15906) {
            throw new IllegalStateException("Can't modify the empty stack.");
        }
        this.tag = tag;
    }

    /** 取 NBT，没有就造一个挂上：模组往里塞自己数据的标准写法。 */
    public class_2487 getOrCreateTag() {
        if (tag == null) {
            setTag(new class_2487());
        }
        return tag;
    }

    /**
     * 子 compound；整栈没有 NBT 时给 {@code null}（上游同——这里的 {@code null} 是**上游约定**的「没有」，
     * 模组拿它判空，所以不能改成空 compound）。
     */
    public class_2487 getChildTag(String childName) {
        return Optional.ofNullable(tag).map(present -> present.method_10562(childName)).orElse(null);
    }

    /** 子 compound，没有就造一个**并挂进父 NBT**（上游同：先改本地对象再写回去）。 */
    public class_2487 getOrCreateChildTag(String childName) {
        getOrCreateTag();
        class_2487 child = tag.method_10562(childName);
        if (!tag.method_10573(childName, class_2520.field_33260)) {
            tag.method_10566(childName, child);
        }
        return child;
    }

    /** 删子 compound；整栈没有 NBT 时无事发生（上游同）。 */
    public void removeChildTag(String childName) {
        Optional.ofNullable(tag).ifPresent(present -> present.method_10551(childName));
    }

    /**
     * <b>未实现，调用即抛</b>：上游是 {@code getFluid().getFluidType().getDescription(this)}。
     * {@code getFluidType} 是 Forge 注入到原版 {@code Fluid} 上的方法（我们的 {@code class_3611} 没有），
     * {@link FluidType} 也还没有 {@code getDescription(FluidStack)} 重载，所以这里取不到「这份栈的」显示名。
     * 用一个猜出来的翻译键代替会把模组设的 {@code descriptionId} 盖掉——显示错名字比报错更难查。
     */
    public class_2561 getDisplayName() {
        throw new UnsupportedOperationException(
                "FLUID_STACK_DISPLAY_NAME_UNSUPPORTED: FluidStack#getDisplayName —— 上游走 "
                        + "Fluid#getFluidType().getDescription(FluidStack)，本宿主的 Fluid(class_3611) 没有 getFluidType，"
                        + "FluidType 也还没有 getDescription(FluidStack)；返回猜出来的翻译键会显示成错误的流体名");
    }

    /** <b>未实现，调用即抛</b>：同 {@link #getDisplayName()}，缺的是同一条链上的 {@code getDescriptionId(FluidStack)}。 */
    public String getTranslationKey() {
        throw new UnsupportedOperationException(
                "FLUID_STACK_TRANSLATION_KEY_UNSUPPORTED: FluidStack#getTranslationKey —— 上游走 "
                        + "Fluid#getFluidType().getDescriptionId(FluidStack)，缺的链与 getDisplayName 相同");
    }

    /** 复制一份（上游：始终是**新实例**，空栈也一样；NBT 在构造器里被深拷贝）。 */
    public FluidStack copy() {
        return new FluidStack(getFluid(), amount, tag);
    }

    /** 同一种流体、同 NBT（不看数量）。上游 {@code equals} 就是这条。 */
    public boolean isFluidEqual(FluidStack other) {
        return getFluid() == other.getFluid() && isFluidStackTagEqual(other);
    }

    private boolean isFluidStackTagEqual(FluidStack other) {
        return Objects.equals(tag, other.tag);
    }

    /** 两份栈的 NBT 是否相同（流体已知相同的情况用这个，省一次流体比较）。 */
    public static boolean areFluidStackTagsEqual(FluidStack stack1, FluidStack stack2) {
        return stack1.isFluidStackTagEqual(stack2);
    }

    /** 同一种流体，且这一份不少于对方。 */
    public boolean containsFluid(FluidStack other) {
        return isFluidEqual(other) && amount >= other.amount;
    }

    /** 同一种流体、同 NBT、同数量三者全等。 */
    public boolean isFluidStackIdentical(FluidStack other) {
        return isFluidEqual(other) && amount == other.amount;
    }

    /**
     * <b>未实现，调用即抛</b>：上游是 {@code FluidUtil.getFluidContained(other).map(this::isFluidEqual).orElse(false)}，
     * 要 {@code ItemStack} 上的 {@code FLUID_HANDLER_ITEM} capability 查询；本宿主的 {@code class_1799}
     * 没有能力注册表。恒返回 {@code false} 会把「桶里装的正是这种流体」判成不同，所以拒绝。
     */
    public boolean isFluidEqual(class_1799 other) {
        throw new UnsupportedOperationException(
                "FLUID_STACK_ITEM_EQUAL_UNSUPPORTED: FluidStack#isFluidEqual(ItemStack) —— 上游走 "
                        + "FluidUtil#getFluidContained（ItemStack 上的 FLUID_HANDLER_ITEM capability），"
                        + "本宿主的 class_1799 没有能力注册表；恒 false 会把同种流体判成不同");
    }

    @Override
    public final int hashCode() {
        int code = 1;
        code = 31 * code + getFluid().hashCode();
        if (tag != null) {
            code = 31 * code + tag.hashCode();
        }
        return code;
    }

    /** 与 {@link #isFluidEqual(FluidStack)} 同一判据（数量不参与），供 Map/Set 使用。 */
    @Override
    public final boolean equals(Object o) {
        if (!(o instanceof FluidStack other)) {
            return false;
        }
        return isFluidEqual(other);
    }

    @Override
    public String toString() {
        return isEmpty ? "FluidStack:EMPTY" : getFluid() + " x " + amount;
    }
}
