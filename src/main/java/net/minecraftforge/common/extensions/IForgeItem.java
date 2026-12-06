package net.minecraftforge.common.extensions;

import net.minecraft.class_1309;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_2680;
import net.minecraft.class_3956;

/**
 * Forge 给 {@code Item} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeItem}）。
 *
 * <p><b>为什么这个接口必须存在</b>：模组调用的 {@code itemStack.getBurnTime(type)}、
 * {@code blockState.isCorrectToolForDrops(stack)} 这类方法**不是原版类上的成员**，而是 Forge 让
 * {@code Item} / {@code ItemStack} 实现的接口里的 {@code default}。我们自己不往原版类里塞成员（那样会和
 * 原版已有的成员撞），所以正确形态是：**接口在这里，接收者类由 L5 在类加载时补 {@code interfaces}**。
 *
 * <p><b>已实现（语义照 {@code javap -p -c} 抄）</b>：
 * <ul>
 *   <li>{@link #getBurnTime(class_1799, class_3956)} —— 字节码就是 {@code iconst_m1 / ireturn}，
 *       即**恒 −1**。这不是偷懒：−1 的含义是「这个物品没有自定义燃烧时间」，调用方（燃料表）据此回落到原版查表。
 *       返回 0 才是错——0 会被当成「不燃烧」。</li>
 *   <li>{@link #isCorrectToolForDrops(class_1799, class_2680)} —— 字节码是
 *       {@code self().isCorrectToolForDrops(state)}，即转调原版 {@code Item#method_7856}。
 *       **不许在这里自己比工具类型**：原版那条已经处理了 tier 与方块标签，重写一遍必然漂移。</li>
 *   <li>{@link #self()} —— 上游是 {@code (Item)(Object)this}，泛型桥接的标准写法。</li>
 * </ul>
 *
 * <p><b>未声明</b>：上游这个接口还有 {@code getMaxStackSize}、{@code onHorseArmorTick}、{@code damageItem}、
 * {@code onItemUseFirst} 等二十余个成员，它们要么需要原版上下文对象、要么要靠宿主生命周期才有意义。
 * 这一批只做 {@code registries}/`crafting` 这两条线上被真实引用的那几个；其余按同一标准逐条补，
 * 补的时候一律以 {@code javap -p -c} 为准。
 */
public interface IForgeItem {

    /** 上游 {@code default Item self()}：把 {@code this} 收回具体类型。 */
    @SuppressWarnings("unchecked")
    default class_1792 self() {
        return (class_1792) (Object) this;
    }

    /**
     * 自定义燃烧时间（tick）。上游恒返回 −1：表示「没有自定义值，按原版燃料表走」。
     * 模组覆盖它给出自己的燃烧时长。
     */
    /**
     * 这一下的攻击会不会让 {@code entity} 的盾失效（上游 {@code IForgeItem#canDisableShield}）。
     *
     * <p><b>上游字节码就一行</b>：{@code aload 4; invokevirtual LivingEntity.canDisableShield(): Z}，
     * 也就是<b>问攻击者</b>（末位形参）而不是问物品——物品侧只是「有没有这个钩子」，判定权在攻击者身上
     * （斧类工具由攻击者实体的状态决定）。{@code m_213824_} 的 intermediary 是 {@code method_42149}（srg2i 查得）。
     */
    default boolean canDisableShield(class_1799 stack, class_1799 shield, class_1309 entity, class_1309 attacker) {
        return attacker.method_42149();
    }

    default int getBurnTime(class_1799 stack, class_3956<?> recipeType) {
        return -1;
    }

    /** 这个物品当工具用时能不能正确采集该方块；转调原版实现（上游同一调用）。 */
    default boolean isCorrectToolForDrops(class_1799 stack, class_2680 state) {
        return self().method_7856(state);
    }
}
