package net.minecraftforge.items;

import net.minecraft.class_1799;

/**
 * 对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.items.ItemHandlerHelper}：
 * 在 {@link IItemHandler} 之上做「同一件物品尽量并进已有堆、再找空槽」的常用动作。
 *
 * <p><b>语义依上游</b>：{@link #insertItem} 返回**没放进去的余量**（放完是 {@code ItemStack.EMPTY}），
 * {@link #insertItemStacked} 先并堆后找空槽，两者都尊重 {@code simulate}——只算不动时不得改任何槽。
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487} 的成员行，与 {@code class_1799} 的 javap 两两对齐）：
 * {@code isEmpty}=`method_7960`、{@code copy}=`method_7972`、{@code getCount}=`method_7947`、
 * {@code setCount}=`method_7939`、{@code grow}=`method_7933`、{@code hasTag}=`method_7963`、
 * {@code getTag}=`method_7969`、{@code isSameItem}=`method_7984`、{@code getMaxStackSize}=`method_7914`。
 *
 * <p><b>与上游的唯一差异</b>：上游 {@code canItemStacksStack} 末尾还比一次
 * {@code a.areCapsCompatible(b)}——那是 Forge 给 {@code ItemStack} 打的补丁，比较两份物品的能力挂载。
 * 我们的物品栈没有能力挂载这一维（能力由 {@code ForgeCapabilities} 按对象另行给出），
 * 所以这一步在语义上恒为真，**不写一个恒真的调用冒充它**。
 *
 * <p><b>没声明</b>：{@code giveItemToPlayer}、{@code calcRedstoneFromInventory} 需要玩家背包与红石比较器
 * 两条我们还没有的链路；不声明它们，调用得到 {@code NoSuchMethodError}，而不是一个猜出来的结果。
 */
public final class ItemHandlerHelper {

    private ItemHandlerHelper() {}

    /**
     * 把一整堆塞进目标容器的所有槽，返回**塞不下的那部分**。
     *
     * <p>逐槽调用 {@link IItemHandler#insertItem}，余量继续往下一槽递；任何一槽放完就提前返回空栈。
     */
    public static class_1799 insertItem(IItemHandler dest, class_1799 stack, boolean simulate) {
        if (dest == null || stack.method_7960()) {
            return stack;
        }
        class_1799 remaining = stack;
        for (int slot = 0; slot < dest.getSlots(); slot++) {
            remaining = dest.insertItem(slot, remaining, simulate);
            if (remaining.method_7960()) {
                return class_1799.field_8037;
            }
        }
        return remaining;
    }

    /**
     * 先往「同类已有堆」里塞，再塞空槽；语义与上游一致（这一步只影响分配顺序，不影响总量）。
     */
    public static class_1799 insertItemStacked(IItemHandler inventory, class_1799 stack, boolean simulate) {
        if (inventory == null || stack.method_7960()) {
            return stack;
        }
        class_1799 remaining = stack;
        if (!remaining.method_7963()) {
            for (int slot = 0; slot < inventory.getSlots(); slot++) {
                class_1799 existing = inventory.getStackInSlot(slot);
                if (canItemStacksStack(existing, remaining)) {
                    remaining = inventory.insertItem(slot, remaining, simulate);
                    if (remaining.method_7960()) {
                        return class_1799.field_8037;
                    }
                }
            }
        }
        return insertItem(inventory, remaining, simulate);
    }

    /** 两堆是不是「同一种物品、带完全相同的 NBT」。空栈永远不与任何东西相等（上游同）。 */
    public static boolean canItemStacksStack(class_1799 a, class_1799 b) {
        if (a.method_7960() || !class_1799.method_7984(a, b) || a.method_7963() != b.method_7963()) {
            return false;
        }
        return !b.method_7963() || a.method_7969().equals(b.method_7969());
    }

    /** 同 {@link #canItemStacksStack} 但允许「一个有 NBT、一个没有」——上游用它做宽松合并。 */
    public static boolean canItemStacksStackRelaxed(class_1799 a, class_1799 b) {
        if (a.method_7960()) {
            return false;
        }
        if (!class_1799.method_7984(a, b)) {
            return false;
        }
        if (a.method_7963() != b.method_7963()) {
            return false;
        }
        return !b.method_7963() || a.method_7969().equals(b.method_7969());
    }

    /**
     * 复制一份并改数量。
     *
     * <p>数量为 0 时返回空栈：空栈在 {@code ItemStack} 的约定里必须是「数量 0 的同一实例语义」，
     * 造一个数量 0 的实体物品会让下游的 {@code isEmpty()} 判据全部失效。
     */
    public static class_1799 copyStackWithSize(class_1799 itemStack, int size) {
        if (size == 0) {
            return class_1799.field_8037;
        }
        class_1799 copy = itemStack.method_7972();
        copy.method_7939(size);
        return copy;
    }
}
