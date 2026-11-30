package net.minecraftforge.items.wrapper;

import net.minecraft.class_1304;
import net.minecraft.class_1309;
import net.minecraft.class_1661;
import net.minecraft.class_1799;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.PlayerArmorInvWrapper}：
 * 玩家背包里的**护甲区**（{@code Inventory#armor}，4 个槽），是 {@link RangedWrapper} 的一段。
 *
 * <p>比基类多出来的只有一件事：插入前先判「这件东西能不能穿到这个槽」。
 * 上游用 {@code ItemStack#canEquip(slot, player)}，那是 Forge 给物品栈打的补丁方法，
 * 我们的 {@code class_1799} 上没有（{@code mojmap-intermediary-a577a487} 全表里都查不到
 * {@code canEquip} 这个名字）。它在 Forge 里的默认实现是
 * {@code Mob.getEquipmentSlotForItem(stack) == armorType}，而 1.20.1 的
 * {@code LivingEntity.getEquipmentSlotForItem}（{@code class_1309.method_32326}）就是同一个判据，
 * 所以这里直接调那个原版方法——语义相同，且**不伪造一个我们这边不存在的方法**。
 *
 * <p><b>照抄下来的上游形态（已知风险，见类末尾）</b>：上游拿 {@code EquipmentSlot#getIndex()}
 * 与 RangedWrapper 的局部下标比较，再额外要求 {@code slot < 4}。
 *
 * <p><b>已核的名字</b>：{@code Inventory}=`class_1661`，{@code items}=`field_7547`、
 * {@code armor}=`field_7548`、{@code player}=`field_7546`；{@code EquipmentSlot}=`class_1304`，
 * {@code values()}=`class_1304.values()`、{@code getType()}=`method_5925`、{@code getIndex()}=`method_5927`，
 * {@code Type.ARMOR}=`class_1304.class_1305.field_6178`；
 * {@code LivingEntity.getEquipmentSlotForItem}=`class_1309.method_32326`（静态）。
 *
 * <p><b>没做的</b>：无。
 */
public class PlayerArmorInvWrapper extends RangedWrapper {

    private final class_1661 inventoryPlayer;

    public PlayerArmorInvWrapper(class_1661 inv) {
        super(new InvWrapper(inv), inv.field_7547.size(), inv.field_7547.size() + inv.field_7548.size());
        inventoryPlayer = inv;
    }

    /**
     * 只有「能穿到该槽的护甲」才进得去；其余原样退回（余量就是全部）。
     *
     * <p>上游用一个可空的局部变量 {@code equ} 承接查找结果，这里改成「找到那一个槽就地判定」——
     * 每个 {@code getIndex()} 只对应一个槽，所以结论完全一致，但不需要一个可能为 null 的中间量。
     */
    @Override
    public class_1799 insertItem(int slot, class_1799 stack, boolean simulate) {
        for (class_1304 candidate : class_1304.values()) {
            if (candidate.method_5925() == class_1304.class_1305.field_6178
                    && candidate.method_5927() == slot) {
                return slot < 4 && !stack.method_7960() && canEquip(candidate, stack)
                        ? super.insertItem(slot, stack, simulate)
                        : stack;
            }
        }
        return stack;
    }

    /** Forge 的 {@code ItemStack#canEquip} 默认实现，用原版那个同判据的方法表达。 */
    private static boolean canEquip(class_1304 equipmentSlot, class_1799 stack) {
        return class_1309.method_32326(stack) == equipmentSlot;
    }

    public class_1661 getInventoryPlayer() {
        return inventoryPlayer;
    }
}
