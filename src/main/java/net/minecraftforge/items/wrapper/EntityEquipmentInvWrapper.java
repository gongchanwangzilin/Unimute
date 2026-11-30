package net.minecraftforge.items.wrapper;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.class_1304;
import net.minecraft.class_1309;
import net.minecraft.class_1799;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.items.ItemHandlerHelper;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.wrapper.EntityEquipmentInvWrapper}：
 * 把 {@link class_1309}（{@code LivingEntity}）的装备槽按**类别**（手 / 甲）暴露成
 * {@link IItemHandlerModifiable}。读写都走 {@code getItemBySlot}/{@code setItemSlot}，
 * 因此改动会落回实体自己的装备栏（渲染、属性、掉落都看那一处），而不是一份影子副本。
 *
 * <p><b>槽下标是「这一类装备里的第几个」，不是 {@code EquipmentSlot} 的全局 index</b>。
 * 上游按 {@code EquipmentSlot.values()} 的顺序收集同类别槽，再用列表下标定位；
 * {@code ArmorInvWrapper} 因此是 0=脚、1=腿、2=胸、3=头（枚举声明顺序），
 * 与玩家背包里的护甲区顺序一致。
 *
 * <p><b>甲槽容量恒为 1</b>：{@link #getSlotLimit(int)} 对手部返回 64、对甲返回 1。
 * 这是上游的语义，不是「随便填的」——护甲不可堆叠，若这里回 64，模组会试图往头里塞 64 顶头盔，
 * {@code setItemSlot} 之后多出来的部分凭空消失。
 *
 * <p><b>simulate 只算不动</b>：{@code simulate=true} 时不得调用 {@code setItemSlot}，
 * 也不得 {@code grow} 实体身上那一份物品——上游为此在「放不下整堆」时先
 * {@code copyStackWithSize} 再写，这里逐条照抄。
 *
 * <p><b>已核的名字</b>（{@code mojmap-intermediary-a577a487} 的成员行 + {@code javap} 两两对齐）：
 * {@code LivingEntity#getItemBySlot}=`class_1309.method_6118`、{@code setItemSlot}=`class_1309.method_5673`；
 * {@code EquipmentSlot}=`class_1304`，{@code values()}=`class_1304.values()`、
 * {@code getType()}=`method_5925`、{@code getIndex()}=`method_5927`，
 * 嵌套的 {@code EquipmentSlot.Type}=`class_1304.class_1305`（一律点号形态书写），
 * {@code Type.HAND}=`field_6177`、{@code Type.ARMOR}=`field_6178`；
 * {@code ItemStack#matches}=`method_7973`、{@code isEmpty}=`method_7960`、
 * {@code getCount}=`method_7947`、{@code getMaxStackSize}=`method_7914`、{@code grow}=`method_7933`、
 * {@code EMPTY}=`field_8037`。
 *
 * <p><b>与上游的一处写法差异</b>：上游 {@code slots} 用 {@code ImmutableList.copyOf} 收口，
 * 这里用 {@link List#copyOf}——同样是不可变副本、同样拒绝 null 元素，
 * 但不必让这个类为了一个「只读列表」去依赖 guava。
 *
 * <p><b>没做的</b>：无。上游公开面全部实现。
 */
public abstract class EntityEquipmentInvWrapper implements IItemHandlerModifiable {

    /** 被包装的实体。 */
    protected final class_1309 entity;

    /** 这个包装器暴露的槽，按 {@code EquipmentSlot.values()} 的顺序。 */
    protected final List<class_1304> slots;

    /**
     * @param entity   被包装的实体
     * @param slotType 暴露哪一类装备（手 / 甲）
     */
    public EntityEquipmentInvWrapper(final class_1309 entity, final class_1304.class_1305 slotType) {
        this.entity = entity;

        final List<class_1304> slots = new ArrayList<class_1304>();

        for (final class_1304 slot : class_1304.values()) {
            if (slot.method_5925() == slotType) {
                slots.add(slot);
            }
        }

        this.slots = List.copyOf(slots);
    }

    @Override
    public int getSlots() {
        return slots.size();
    }

    /** 实体身上那一份物品的**原始对象**（不 copy，与 {@code InvWrapper#getStackInSlot} 同理）。 */
    @Override
    public class_1799 getStackInSlot(final int slot) {
        return entity.method_6118(validateSlotIndex(slot));
    }

    @Override
    public class_1799 insertItem(final int slot, final class_1799 stack, final boolean simulate) {
        if (stack.method_7960()) {
            return class_1799.field_8037;
        }

        final class_1304 equipmentSlot = validateSlotIndex(slot);

        final class_1799 existing = entity.method_6118(equipmentSlot);

        int limit = getStackLimit(slot, stack);

        if (!existing.method_7960()) {
            if (!ItemHandlerHelper.canItemStacksStack(stack, existing)) {
                return stack;
            }

            limit -= existing.method_7947();
        }

        if (limit <= 0) {
            return stack;
        }

        boolean reachedLimit = stack.method_7947() > limit;

        if (!simulate) {
            if (existing.method_7960()) {
                entity.method_5673(equipmentSlot,
                        reachedLimit ? ItemHandlerHelper.copyStackWithSize(stack, limit) : stack);
            } else {
                existing.method_7933(reachedLimit ? limit : stack.method_7947());
            }
        }

        return reachedLimit
                ? ItemHandlerHelper.copyStackWithSize(stack, stack.method_7947() - limit)
                : class_1799.field_8037;
    }

    /**
     * 取出。
     *
     * <p>上限取**物品自己**的堆叠上限（{@code existing.getMaxStackSize()}），不是槽容量——
     * 甲槽容量是 1，若用槽容量做上限，一次取 64 也只会给 1，与上游不符。
     */
    @Override
    public class_1799 extractItem(final int slot, final int amount, final boolean simulate) {
        if (amount == 0) {
            return class_1799.field_8037;
        }

        final class_1304 equipmentSlot = validateSlotIndex(slot);

        final class_1799 existing = entity.method_6118(equipmentSlot);

        if (existing.method_7960()) {
            return class_1799.field_8037;
        }

        final int toExtract = Math.min(amount, existing.method_7914());

        if (existing.method_7947() <= toExtract) {
            if (!simulate) {
                entity.method_5673(equipmentSlot, class_1799.field_8037);
            }

            return existing;
        } else {
            if (!simulate) {
                entity.method_5673(equipmentSlot,
                        ItemHandlerHelper.copyStackWithSize(existing, existing.method_7947() - toExtract));
            }

            return ItemHandlerHelper.copyStackWithSize(existing, toExtract);
        }
    }

    /** 手部槽 64，甲槽 1（见类注释：甲不可堆叠，写多了会凭空消失）。 */
    @Override
    public int getSlotLimit(final int slot) {
        final class_1304 equipmentSlot = validateSlotIndex(slot);
        return equipmentSlot.method_5925() == class_1304.class_1305.field_6178 ? 1 : 64;
    }

    /** 某个槽对某份物品的实际上限（上游留给子类的覆写点）。 */
    protected int getStackLimit(final int slot, final class_1799 stack) {
        return Math.min(getSlotLimit(slot), stack.method_7914());
    }

    /**
     * 直接覆盖槽内容。
     *
     * <p>先比一次 {@code ItemStack.matches}：内容一样就不写。上游这么做是因为
     * {@code setItemSlot} 会触发属性重算与装备变化广播，每 tick 无条件写一次会让实体反复重建属性。
     */
    @Override
    public void setStackInSlot(final int slot, final class_1799 stack) {
        final class_1304 equipmentSlot = validateSlotIndex(slot);
        if (class_1799.method_7973(entity.method_6118(equipmentSlot), stack)) {
            return;
        }
        entity.method_5673(equipmentSlot, stack);
    }

    /** 实体的装备槽不挑物品（挑不挑是 {@code canEquip} 的事，不在这个接口上）。 */
    @Override
    public boolean isItemValid(int slot, class_1799 stack) {
        return true;
    }

    protected class_1304 validateSlotIndex(final int slot) {
        if (slot < 0 || slot >= slots.size()) {
            throw new IllegalArgumentException("Slot " + slot + " not in valid range - [0," + slots.size() + ")");
        }

        return slots.get(slot);
    }

    /**
     * 建出这一实体的一套能力句柄：{@code [0]}=手、{@code [1]}=甲、{@code [2]}=两者合一的连续槽序列。
     *
     * <p>返回 {@code LazyOptional[]} 而不是实例数组：每个元素都是可失效的延迟句柄，
     * 实体被移除时上层可以逐个 {@code invalidate()}。
     */
    public static LazyOptional<IItemHandlerModifiable>[] create(class_1309 entity) {
        @SuppressWarnings("unchecked")
        LazyOptional<IItemHandlerModifiable>[] ret = new LazyOptional[3];
        ret[0] = LazyOptional.of(() -> new EntityHandsInvWrapper(entity));
        ret[1] = LazyOptional.of(() -> new EntityArmorInvWrapper(entity));
        ret[2] = LazyOptional.of(() -> new CombinedInvWrapper(ret[0].orElse(null), ret[1].orElse(null)));
        return ret;
    }
}
