package net.minecraftforge.items.wrapper;

import java.util.Objects;
import java.util.function.IntUnaryOperator;
import net.minecraft.class_1278;
import net.minecraft.class_1799;
import net.minecraft.class_1802;
import net.minecraft.class_2350;
import net.minecraft.class_2589;
import net.minecraft.class_2609;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.items.ItemHandlerHelper;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.SidedInvWrapper}：
 * 把一个 {@link class_1278}（{@code WorldlyContainer}）**按朝向**包成 {@link IItemHandlerModifiable}。
 *
 * <p>方块的每个面允许的槽不一样（熔炉上面只进原料、下面只出成品、侧面只进燃料），
 * {@code WorldlyContainer} 用三张表回答这件事：{@code getSlotsForFace(side)} 给出该面的槽列表，
 * {@code canPlaceItemThroughFace}/{@code canTakeItemThroughFace} 给出该面能不能进/出。
 * 因此这里的<b>下标是「该面的第几个槽」，不是容器全局下标</b>，所有成员都先经 {@link #getSlot} 折一次。
 * 折不到（下标超出该面的槽数）时给 {@code -1}——这是上游的「这个面没有这个槽」的表达，
 * 不是我们把错误吞掉：读给空栈、写忽略、插入原样退回、取出空栈。
 *
 * <p><b>与能力方向的一路一致</b>：调用方拿到的是 {@code getCapability(dir)} 给出的那一份 wrapper，
 * 它内部的 {@code side} 就是 {@code dir}。所以这里绝不能再自己判一次方向——一旦两处判据不同源，
 * 模组会拿 A 面的处理器去读 B 面的槽，读出来「有东西但拿不走」这种谁都不信的结论。
 *
 * <p><b>两处上游特例，逐条照抄</b>：
 * <ul>
 *   <li>酿造台前三个槽（瓶位）容量封顶 1——原版靠 {@code canPlaceItem} 在已有物品时返回 false 来实现，
 *       但那对「一次塞一堆」的模组插入无效，所以上游在这里额外封顶；</li>
 *   <li>熔炉燃料槽只收 1 个桶——同理，空槽插入时把上限压到 1。</li>
 * </ul>
 * 两处都用 {@code lambda} 装好，避免在热路径里反复 {@code instanceof}（上游注释明写这一点）。
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487} 的成员行 + {@code javap} 两两对齐）：
 * {@code WorldlyContainer}=`class_1278`，{@code getSlotsForFace}=`method_5494`、
 * {@code canPlaceItemThroughFace}=`method_5492`、{@code canTakeItemThroughFace}=`method_5493`；
 * {@code Container} 一侧的 {@code getItem}=`method_5438`、{@code setItem}=`method_5447`、
 * {@code removeItem}=`method_5434`、{@code setChanged}=`method_5431`、{@code canPlaceItem}=`method_5437`、
 * {@code getMaxStackSize}=`method_5444`；{@code Direction}=`class_2350`；
 * {@code Items.BUCKET}=`class_1802.field_8550`、{@code ItemStack#is(Item)}=`method_31574`；
 * {@code BrewingStandBlockEntity}=`class_2589`、{@code AbstractFurnaceBlockEntity}=`class_2609`。
 *
 * <p><b>与上游的一处写法差异</b>：{@link #hashCode()} 里 {@code side == null} 的三元换成
 * {@code Objects.hashCode(side)}——对 null 返回 0，与上游取值完全相同，但不用写空分支。
 *
 * <p><b>没做的</b>：无。上游公开面全部实现。
 */
public class SidedInvWrapper implements IItemHandlerModifiable {

    protected final class_1278 inv;

    protected final class_2350 side;

    private final IntUnaryOperator slotLimit;

    private final SidedInvWrapper.InsertLimit newStackInsertLimit;

    /** 「空槽插入时这一堆实际能放多少」——酿造台/熔炉两条特例的唯一差异点，装成函数避免热路径反复判类型。 */
    private interface InsertLimit {

        int limitInsert(int wrapperSlot, int invSlot, class_1799 stack);
    }

    /**
     * 按给定朝向一次性建出若干个包装器（每个朝向一份，互不共享状态）。
     *
     * <p>上游返回 {@code LazyOptional[]} 而不是数组本身：能力句柄要能被 {@code invalidate()}，
     * 所以每个元素都必须是一个独立的延迟句柄。
     */
    @SuppressWarnings("unchecked")
    public static LazyOptional<IItemHandlerModifiable>[] create(class_1278 inv, class_2350... sides) {
        LazyOptional<IItemHandlerModifiable>[] ret = new LazyOptional[sides.length];
        for (int x = 0; x < sides.length; x++) {
            final class_2350 side = sides[x];
            ret[x] = LazyOptional.of(() -> new SidedInvWrapper(inv, side));
        }
        return ret;
    }

    public SidedInvWrapper(class_1278 inv, class_2350 side) {
        this.inv = inv;
        this.side = side;

        // 两个原版特例：原版的 canPlaceItem 靠「已有物品就返回 false」把某些槽限成 1，
        // 这对一次塞一堆的模组插入不管用，所以在这里把上限直接压下来。
        if (inv instanceof class_2589) {
            this.slotLimit = wrapperSlot -> getSlot(inv, wrapperSlot, side) < 3 ? 1 : inv.method_5444();
        } else {
            this.slotLimit = wrapperSlot -> inv.method_5444();
        }
        if (inv instanceof class_2609) {
            this.newStackInsertLimit = (wrapperSlot, invSlot, stack) -> invSlot == 1
                    && stack.method_31574(class_1802.field_8550)
                    ? 1
                    : Math.min(stack.method_7914(), getSlotLimit(wrapperSlot));
        } else {
            this.newStackInsertLimit = (wrapperSlot, invSlot, stack) ->
                    Math.min(stack.method_7914(), getSlotLimit(wrapperSlot));
        }
    }

    /**
     * 面上的第 {@code slot} 个槽对应的容器全局下标；超出该面的槽数给 {@code -1}。
     *
     * <p>负下标不在这里拦：上游不拦，包的是一个真容器时越界由容器自己抛，
     * 这里改成静默 {@code -1} 会让「传错了下标」变成「读到空槽」。
     */
    public static int getSlot(class_1278 inv, int slot, class_2350 side) {
        int[] slots = inv.method_5494(side);
        if (slot < slots.length) {
            return slots[slot];
        }
        return -1;
    }

    /**
     * 相等判据与上游同：同一个容器**且**同一朝向（朝向也是这条包装器的身份）。
     *
     * <p>同样写成布尔表达式：{@code instanceof} 包住了 null 的情形，不需要空分支。
     */
    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof SidedInvWrapper that
                && getClass() == o.getClass()
                && inv.equals(that.inv)
                && side == that.side);
    }

    @Override
    public int hashCode() {
        int result = inv.hashCode();
        result = 31 * result + Objects.hashCode(side);
        return result;
    }

    /** 这个面能看见的槽数（不是容器的总槽数）。 */
    @Override
    public int getSlots() {
        return inv.method_5494(side).length;
    }

    @Override
    public class_1799 getStackInSlot(int slot) {
        int i = getSlot(inv, slot, side);
        return i == -1 ? class_1799.field_8037 : inv.method_5438(i);
    }

    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        if (stack.method_7960()) {
            return class_1799.field_8037;
        }

        int slot1 = getSlot(inv, slot, side);

        if (slot1 == -1) {
            return stack;
        }

        class_1799 stackInSlot = inv.method_5438(slot1);

        int m;
        if (!stackInSlot.method_7960()) {
            if (stackInSlot.method_7947() >= Math.min(stackInSlot.method_7914(), getSlotLimit(slot))) {
                return stack;
            }

            if (!ItemHandlerHelper.canItemStacksStack(stack, stackInSlot)) {
                return stack;
            }

            if (!inv.method_5492(slot1, stack, side) || !inv.method_5437(slot1, stack)) {
                return stack;
            }

            m = Math.min(stack.method_7914(), getSlotLimit(slot)) - stackInSlot.method_7947();

            if (stack.method_7947() <= m) {
                if (!simulate) {
                    class_1799 copy = stack.method_7972();
                    copy.method_7933(stackInSlot.method_7947());
                    setInventorySlotContents(slot1, copy);
                }

                return class_1799.field_8037;
            } else {
                // 先 copy 再拆分：simulate 分支要 shrink，不能动调用方的那一份
                stack = stack.method_7972();
                if (!simulate) {
                    class_1799 copy = stack.method_7971(m);
                    copy.method_7933(stackInSlot.method_7947());
                    setInventorySlotContents(slot1, copy);
                    return stack;
                } else {
                    stack.method_7934(m);
                    return stack;
                }
            }
        } else {
            if (!inv.method_5492(slot1, stack, side) || !inv.method_5437(slot1, stack)) {
                return stack;
            }

            m = newStackInsertLimit.limitInsert(slot, slot1, stack);

            if (m < stack.method_7947()) {
                // 同上：copy 一次，之后 split/shrink 只作用在副本上
                stack = stack.method_7972();
                if (!simulate) {
                    setInventorySlotContents(slot1, stack.method_7971(m));
                    return stack;
                } else {
                    stack.method_7934(m);
                    return stack;
                }
            } else {
                if (!simulate) {
                    setInventorySlotContents(slot1, stack);
                }
                return class_1799.field_8037;
            }
        }
    }

    @Override
    public void setStackInSlot(int slot, class_1799 stack) {
        int slot1 = getSlot(inv, slot, side);

        if (slot1 != -1) {
            setInventorySlotContents(slot1, stack);
        }
    }

    /**
     * 写槽并标脏。
     *
     * <p>{@code setChanged()} 放在 {@code setItem} <b>之前</b>：上游注释写的是
     * 「让原版知道有更新，由处理器负责这件事而不是调用方」，顺序照抄。
     */
    private void setInventorySlotContents(int slot, class_1799 stack) {
        inv.method_5431();
        inv.method_5447(slot, stack);
    }

    @Override
    public class_1799 extractItem(int slot, int amount, boolean simulate) {
        if (amount == 0) {
            return class_1799.field_8037;
        }

        int slot1 = getSlot(inv, slot, side);

        if (slot1 == -1) {
            return class_1799.field_8037;
        }

        class_1799 stackInSlot = inv.method_5438(slot1);

        if (stackInSlot.method_7960()) {
            return class_1799.field_8037;
        }

        if (!inv.method_5493(slot1, stackInSlot, side)) {
            return class_1799.field_8037;
        }

        if (simulate) {
            if (stackInSlot.method_7947() < amount) {
                return stackInSlot.method_7972();
            } else {
                class_1799 copy = stackInSlot.method_7972();
                copy.method_7939(amount);
                return copy;
            }
        } else {
            int m = Math.min(stackInSlot.method_7947(), amount);
            class_1799 ret = inv.method_5434(slot1, m);
            inv.method_5431();
            return ret;
        }
    }

    /** 该面的槽容量：通常就是容器上限；酿造台前三个槽封顶 1。 */
    @Override
    public int getSlotLimit(int slot) {
        return slotLimit.applyAsInt(slot);
    }

    @Override
    public boolean isItemValid(int slot, class_1799 stack) {
        int slot1 = getSlot(inv, slot, side);
        return slot1 != -1 && inv.method_5437(slot1, stack);
    }
}
