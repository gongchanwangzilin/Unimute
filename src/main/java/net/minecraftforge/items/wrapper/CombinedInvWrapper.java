package net.minecraftforge.items.wrapper;

import net.minecraft.class_1799;
import net.minecraftforge.items.IItemHandlerModifiable;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.CombinedInvWrapper}：
 * 把多个 {@link IItemHandlerModifiable} **首尾相接**成一个，对外是一条连续的槽位序列。
 *
 * <p>{@code baseIndex[i]} 记的是第 {@code i} 个容器之前所有容器的槽位数之和（即该容器的起始偏移），
 * {@link #getIndexForSlot(int)} 用「减完仍为负」找归属，{@link #getSlotFromIndex} 再把全局下标折回该容器内的下标。
 *
 * <p><b>越界是上游语义，不是缺陷</b>：找不到归属时 {@code getIndexForSlot} 给 -1，
 * {@code getHandlerFromIndex} 把它折成 {@link EmptyHandler#INSTANCE}，于是越界插入原样退回、越界取出拿到空栈、
 * 容量为 0、接受性为 false。这一条链路必须保留——模组常拿「离这条链有多远」的探测式读取来判断容器形状，
 * 越界抛异常会让它们整条路径断掉。
 *
 * <p><b>已核的名字</b>：只用到 {@code class_1799} 与我们自己的 {@link IItemHandlerModifiable}。
 */
public class CombinedInvWrapper implements IItemHandlerModifiable {

    /** 参与组合的容器，顺序即槽位顺序。 */
    protected final IItemHandlerModifiable[] itemHandler;

    /** 每个容器的起始偏移（累加前缀和）。 */
    protected final int[] baseIndex;

    /** 槽位总数。 */
    protected final int slotCount;

    public CombinedInvWrapper(IItemHandlerModifiable... itemHandler) {
        this.itemHandler = itemHandler;
        this.baseIndex = new int[itemHandler.length];
        int index = 0;
        for (int i = 0; i < itemHandler.length; i++) {
            index += itemHandler[i].getSlots();
            baseIndex[i] = index;
        }
        this.slotCount = index;
    }

    /** 全局下标落在第几个容器里；越界给 -1。 */
    protected int getIndexForSlot(int slot) {
        if (slot < 0) {
            return -1;
        }

        for (int i = 0; i < baseIndex.length; i++) {
            if (slot - baseIndex[i] < 0) {
                return i;
            }
        }
        return -1;
    }

    /** 容器下标折成实例；越界给空容器（不是 null，也不是异常——见类注释）。 */
    protected IItemHandlerModifiable getHandlerFromIndex(int index) {
        if (index < 0 || index >= itemHandler.length) {
            return (IItemHandlerModifiable) EmptyHandler.INSTANCE;
        }
        return itemHandler[index];
    }

    /** 全局下标折成容器内下标。 */
    protected int getSlotFromIndex(int slot, int index) {
        if (index <= 0 || index >= baseIndex.length) {
            return slot;
        }
        return slot - baseIndex[index - 1];
    }

    @Override
    public void setStackInSlot(int slot, class_1799 stack) {
        int index = getIndexForSlot(slot);
        IItemHandlerModifiable handler = getHandlerFromIndex(index);
        slot = getSlotFromIndex(slot, index);
        handler.setStackInSlot(slot, stack);
    }

    @Override
    public int getSlots() {
        return slotCount;
    }

    @Override
    public class_1799 getStackInSlot(int slot) {
        int index = getIndexForSlot(slot);
        IItemHandlerModifiable handler = getHandlerFromIndex(index);
        slot = getSlotFromIndex(slot, index);
        return handler.getStackInSlot(slot);
    }

    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        int index = getIndexForSlot(slot);
        IItemHandlerModifiable handler = getHandlerFromIndex(index);
        slot = getSlotFromIndex(slot, index);
        return handler.insertItem(slot, stack, simulate);
    }

    @Override
    public class_1799 extractItem(int slot, int amount, boolean simulate) {
        int index = getIndexForSlot(slot);
        IItemHandlerModifiable handler = getHandlerFromIndex(index);
        slot = getSlotFromIndex(slot, index);
        return handler.extractItem(slot, amount, simulate);
    }

    @Override
    public int getSlotLimit(int slot) {
        int index = getIndexForSlot(slot);
        IItemHandlerModifiable handler = getHandlerFromIndex(index);
        int localSlot = getSlotFromIndex(slot, index);
        return handler.getSlotLimit(localSlot);
    }

    @Override
    public boolean isItemValid(int slot, class_1799 stack) {
        int index = getIndexForSlot(slot);
        IItemHandlerModifiable handler = getHandlerFromIndex(index);
        int localSlot = getSlotFromIndex(slot, index);
        return handler.isItemValid(localSlot, stack);
    }
}
