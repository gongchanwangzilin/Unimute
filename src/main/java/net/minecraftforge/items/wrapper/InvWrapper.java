package net.minecraftforge.items.wrapper;

import net.minecraft.class_1263;
import net.minecraft.class_1799;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.items.ItemHandlerHelper;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.InvWrapper}：
 * 把一个 {@link class_1263}（{@code Container}）包成 {@link IItemHandlerModifiable}。
 *
 * <p>其余所有 wrapper 的基座都在这里：{@code SidedInvWrapper} 是它的方向过滤版，
 * {@code RangedWrapper}/{@code CombinedInvWrapper} 包的都是它的实例，玩家那几个 wrapper
 * 最终也落回同一个 {@code Container}。
 *
 * <p><b>读是内部引用，不 copy</b>：{@link #getStackInSlot(int)} 直接返回
 * {@code inv.getItem(slot)} 那个对象本身。上游就是这样——模组拿到它之后可能在别处
 * {@code grow}/{@code shrink}，那是模组自己的写法；我们这里再 copy 一次会让
 * 「读到的堆」与「容器里的堆」变成两个对象，模组改副本后容器不跟着变，行为就对不上了。
 *
 * <p><b>写走 {@code setItem} + {@code setChanged}</b>：上游每次真的改了内容都调
 * {@code inv.setChanged()}，方块实体靠它标脏。少这一下不会崩，但存档时改动物品会丢。
 *
 * <p><b>simulate 只算不动</b>：{@code simulate=true} 时任何分支都不得调用
 * {@code setItem}/{@code removeItem}/{@code setChanged}，也不得改动入参物品。
 * 上游为此在「放不下整堆」的分支里先 {@code stack.copy()} 再 {@code split}/{@code shrink}，
 * 就是为了不碰调用方那一份；这里逐条照抄，包括那个 copy 的位置。
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487} 的成员行 + {@code javap} 两两对齐）：
 * {@code Container#getContainerSize}=`method_5439`、{@code getItem}=`method_5438`、
 * {@code setItem}=`method_5447`、{@code removeItem}=`method_5434`、{@code setChanged}=`method_5431`、
 * {@code canPlaceItem}=`method_5437`、{@code getMaxStackSize}=`method_5444`；
 * {@code ItemStack#isEmpty}=`method_7960`、{@code getCount}=`method_7947`、
 * {@code getMaxStackSize}=`method_7914`、{@code copy}=`method_7972`、{@code grow}=`method_7933`、
 * {@code shrink}=`method_7934`、{@code split}=`method_7971`、{@code setCount}=`method_7939`、
 * {@code EMPTY}=`field_8037`。
 *
 * <p><b>没做的</b>：无。上游这个类的公开面是 8 个成员 + {@code getInv()}，全部实现。
 */
public class InvWrapper implements IItemHandlerModifiable {

    private final class_1263 inv;

    public InvWrapper(class_1263 inv) {
        this.inv = inv;
    }

    /**
     * 两个包装器相等，当且仅当它们包的是同一个容器实例（上游同，按底层容器判身份）。
     *
     * <p>写成一个布尔表达式而不是「{@code o == null} 就 {@code return false}」：
     * {@code instanceof} 对 null 直接给 false，结论与上游逐字一致，且不需要一个空分支。
     */
    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof InvWrapper that
                && getClass() == o.getClass()
                && getInv().equals(that.getInv()));
    }

    @Override
    public int hashCode() {
        return getInv().hashCode();
    }

    @Override
    public int getSlots() {
        return getInv().method_5439();
    }

    /** 容器里那一份**原始对象**（不 copy），见类注释。 */
    @Override
    public class_1799 getStackInSlot(int slot) {
        return getInv().method_5438(slot);
    }

    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        if (stack.method_7960()) {
            return class_1799.field_8037;
        }

        class_1799 stackInSlot = getInv().method_5438(slot);

        int m;
        if (!stackInSlot.method_7960()) {
            if (stackInSlot.method_7947() >= Math.min(stackInSlot.method_7914(), getSlotLimit(slot))) {
                return stack;
            }

            if (!ItemHandlerHelper.canItemStacksStack(stack, stackInSlot)) {
                return stack;
            }

            if (!getInv().method_5437(slot, stack)) {
                return stack;
            }

            m = Math.min(stack.method_7914(), getSlotLimit(slot)) - stackInSlot.method_7947();

            if (stack.method_7947() <= m) {
                if (!simulate) {
                    class_1799 copy = stack.method_7972();
                    copy.method_7933(stackInSlot.method_7947());
                    getInv().method_5447(slot, copy);
                    getInv().method_5431();
                }

                return class_1799.field_8037;
            } else {
                // 先 copy 再拆分：simulate 分支要 shrink，不能动调用方的那一份
                stack = stack.method_7972();
                if (!simulate) {
                    class_1799 copy = stack.method_7971(m);
                    copy.method_7933(stackInSlot.method_7947());
                    getInv().method_5447(slot, copy);
                    getInv().method_5431();
                    return stack;
                } else {
                    stack.method_7934(m);
                    return stack;
                }
            }
        } else {
            if (!getInv().method_5437(slot, stack)) {
                return stack;
            }

            m = Math.min(stack.method_7914(), getSlotLimit(slot));
            if (m < stack.method_7947()) {
                // 同上：copy 一次，之后 split/shrink 只作用在副本上
                stack = stack.method_7972();
                if (!simulate) {
                    getInv().method_5447(slot, stack.method_7971(m));
                    getInv().method_5431();
                    return stack;
                } else {
                    stack.method_7934(m);
                    return stack;
                }
            } else {
                if (!simulate) {
                    getInv().method_5447(slot, stack);
                    getInv().method_5431();
                }
                return class_1799.field_8037;
            }
        }
    }

    @Override
    public class_1799 extractItem(int slot, int amount, boolean simulate) {
        if (amount == 0) {
            return class_1799.field_8037;
        }

        class_1799 stackInSlot = getInv().method_5438(slot);

        if (stackInSlot.method_7960()) {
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

            class_1799 decrStackSize = getInv().method_5434(slot, m);
            getInv().method_5431();
            return decrStackSize;
        }
    }

    @Override
    public void setStackInSlot(int slot, class_1799 stack) {
        getInv().method_5447(slot, stack);
    }

    /** 槽容量取**容器**的上限（{@code Container#getMaxStackSize}，默认 64），不是物品自己的。 */
    @Override
    public int getSlotLimit(int slot) {
        return getInv().method_5444();
    }

    @Override
    public boolean isItemValid(int slot, class_1799 stack) {
        return getInv().method_5437(slot, stack);
    }

    public class_1263 getInv() {
        return inv;
    }
}
