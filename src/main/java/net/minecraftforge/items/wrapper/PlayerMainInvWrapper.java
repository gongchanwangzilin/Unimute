package net.minecraftforge.items.wrapper;

import net.minecraft.class_1661;
import net.minecraft.class_1799;
import net.minecraft.class_3222;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.PlayerMainInvWrapper}：
 * 玩家背包的**主区**（{@code Inventory#items}，36 个槽，不含护甲与副手）。
 *
 * <p>比 {@link RangedWrapper} 多的是**捡取动画**：插入成功之后，让客户端把那个槽抖一下、
 * 让服务端把这个容器的变更广播给客户端。少了这一步不会崩，但模组把物品塞进玩家背包时，
 * 玩家看不到「物品飞进来」的动效，界面上那一格直到下一次同步才刷新——上游注释写的就是
 * {@code the stack in the slot changed, animate it}，这里逐条照抄。
 *
 * <p><b>判「有没有变化」用手上这一次调用的余量比</b>：{@code rest.getCount() != stack.getCount()}
 * 等价于「至少塞进去一个」。注意比较的是两份物品的**数量**，不是对象身份——上游同。
 *
 * <p><b>已核的名字</b>：{@code Inventory}=`class_1661`，{@code items}=`field_7547`、{@code player}=`field_7546`；
 * {@code Player.containerMenu}=`class_1657.field_7512`（类型 {@code AbstractContainerMenu}）、
 * {@code AbstractContainerMenu#broadcastChanges}=`class_1702.method_7623`；
 * {@code Entity#level()}=`class_1297.method_37908`、{@code Level#isClientSide}=`class_1937.field_9236`；
 * {@code ItemStack#setPopTime}=`class_1799.method_7912`；{@code ServerPlayer}=`class_3222`。
 *
 * <p><b>没做的</b>：无。
 */
public class PlayerMainInvWrapper extends RangedWrapper {

    private final class_1661 inventoryPlayer;

    public PlayerMainInvWrapper(class_1661 inv) {
        super(new InvWrapper(inv), 0, inv.field_7547.size());
        inventoryPlayer = inv;
    }

    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        class_1799 rest = super.insertItem(slot, stack, simulate);
        if (rest.method_7947() != stack.method_7947()) {
            // 那个槽的内容变了，播一下动画
            class_1799 inSlot = getStackInSlot(slot);
            if (!inSlot.method_7960()) {
                if (getInventoryPlayer().field_7546.method_37908().field_9236) {
                    inSlot.method_7912(5);
                } else if (getInventoryPlayer().field_7546 instanceof class_3222) {
                    getInventoryPlayer().field_7546.field_7512.method_7623();
                }
            }
        }
        return rest;
    }

    public class_1661 getInventoryPlayer() {
        return inventoryPlayer;
    }
}
