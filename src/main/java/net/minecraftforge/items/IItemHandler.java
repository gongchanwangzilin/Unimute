package net.minecraftforge.items;

import net.minecraft.class_1799;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.IItemHandler}。
 *
 * <p>物品容器的最小面：六个成员，{@code javap} 原文逐个照抄。create 侧引用 63 次，其中
 * {@code insertItem}/{@code extractItem}/{@code getStackInSlot}/{@code getSlots} 是主路径。
 *
 * <p><b>语义照上游</b>：{@code insertItem}/{@code extractItem} 返回**剩下的/实际取出的**那一份物品，
 * 不是 boolean；{@code simulate=true} 只算不动。形状对了才算实现——把返回值改成占位会让模组的
 * 「装进去了多少」算错，而日志里一切正常。
 */
public interface IItemHandler {

    /** 槽位数。 */
    int getSlots();

    /** 第 {@code slot} 个槽里的物品（空槽给 {@code ItemStack.EMPTY}，不是 null）。 */
    class_1799 getStackInSlot(int slot);

    /** 往 {@code slot} 放物品，返回**没放进去的余量**；{@code simulate} 只算不动。 */
    class_1799 insertItem(int slot, class_1799 stack, boolean simulate);

    /** 从 {@code slot} 取 {@code amount} 个，返回**实际取出的那一份**；{@code simulate} 只算不动。 */
    class_1799 extractItem(int slot, int amount, boolean simulate);

    /** 这个槽的容量上限。 */
    int getSlotLimit(int slot);

    /** 这个槽收不收这种物品。 */
    boolean isItemValid(int slot, class_1799 stack);
}
