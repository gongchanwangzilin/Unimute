package net.minecraftforge.items.wrapper;

import net.minecraft.class_1799;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.EmptyHandler}：
 * **零容量**的物品容器。
 *
 * <p>{@link #getSlots()} 返回 0 是**合法状态**，不是缺陷——上游 {@code CombinedInvWrapper} 的
 * 越界归属、能力查询拿不到时的兜底，都拿它当「这里没有槽」的答案。所以这个类必须真能回答，
 * 而不是抛「未实现」。
 *
 * <p><b>语义照上游</b>：{@code insertItem} 原样返回入参（一个都放不进去，余量就是全部），
 * {@code extractItem} 返回空栈，{@code getStackInSlot} 对任何下标都返回空栈，{@code setStackInSlot}
 * 是空方法，{@code getSlotLimit} 为 0，{@code isItemValid} 为 false。
 * 后两条「读什么都没有、写什么也不发生」是**零槽容器本身的契约**，不是把错误吞掉：
 * 零槽意味着没有可读的内容、没有可写的目标，答案就是「空」与「无事」。一个无条件读 slot 0 的模组
 * 在我们这里拿到空栈、照常往下走，这才是上游行为；让它崩掉是误杀。
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487} 与 {@code javap} 对齐）：
 * {@code ItemStack.EMPTY}=`class_1799.field_8037`（任务书里写的 `field_8096` 在 1.20.1 的
 * intermediary jar 里不存在，这是实际存在的那一个）。
 */
public class EmptyHandler implements IItemHandlerModifiable {

    /** 共享实例：整个计划里只需要一个「没有槽」的答案。 */
    public static final IItemHandler INSTANCE = new EmptyHandler();

    @Override
    public int getSlots() {
        return 0;
    }

    /** 上游契约：零槽容器读任何下标都得到空栈——不是静默吞错，是没有东西可读。 */
    @Override
    public class_1799 getStackInSlot(int slot) {
        return class_1799.field_8037;
    }

    /** 一个都放不进去：余量就是入参本身。 */
    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        return stack;
    }

    /** 没有东西可取：返回空栈。 */
    @Override
    public class_1799 extractItem(int slot, int amount, boolean simulate) {
        return class_1799.field_8037;
    }

    /** 上游契约：零槽容器写任何下标都不发生任何事——不是静默吞错，是没有槽可写。 */
    @Override
    public void setStackInSlot(int slot, class_1799 stack) {
        // 上游为空方法：零槽，没有落点。
    }

    /** 槽位不存在的容量：0。 */
    @Override
    public int getSlotLimit(int slot) {
        return 0;
    }

    /** 没有任何一个槽会接收物品。 */
    @Override
    public boolean isItemValid(int slot, class_1799 stack) {
        return false;
    }
}
