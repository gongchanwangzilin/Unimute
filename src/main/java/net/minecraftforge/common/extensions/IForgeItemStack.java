package net.minecraftforge.common.extensions;

import net.minecraft.class_1309;
import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_3956;

/**
 * Forge 给 {@code ItemStack} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgeItemStack}）。
 *
 * <p>模组的 {@code stack.getBurnTime(type)} 就是打在这个接口的 {@code default} 上——请求类是
 * {@code ItemStack}，方法来自这里。所以「原版类没有那个方法」不等于「模组会链接失败」：
 * 只要接口在、且 L5 在加载期把接口补进 {@code ItemStack} 的 {@code interfaces} 表，调用就能解析。
 *
 * <p><b>已实现（{@code javap -p -c} 原文）</b>：{@link #getBurnTime(class_3956)} =
 * {@code self().getItem().getBurnTime(self(), recipeType)}——**转调物品自己的实现**，不在这里算燃料。
 * 物品那一侧的默认值见 {@link IForgeItem#getBurnTime}（−1 = 没有自定义值）。
 *
 * <p><b>未声明</b>：上游还有 {@code onItemUseFirst}、{@code getCapability}（经由
 * {@code CapabilityProvider} 超类）等成员。{@code getCapability} 属于 capabilities 整链，
 * 按计划单独一批做：**在没有真实状态容器之前返回 {@code LazyOptional.empty()} 会让模组以为
 * 「这个物品没有该能力」然后静默少功能**，所以那一批要么给出真容器，要么带码抛。
 */
public interface IForgeItemStack {

    /** 上游 {@code default ItemStack self()}。 */
    @SuppressWarnings("unchecked")
    default class_1799 self() {
        return (class_1799) (Object) this;
    }

    /**
     * 这个物品栈的燃烧时间，转调物品自己的 {@link IForgeItem#getBurnTime}。
     *
     * <p>{@code getItem()} 返回的是 {@code class_1792}，在 Forge 世界里它实现了 {@link IForgeItem}。
     * 我们这边不往原版类里塞成员，所以这里先按接口收窄再调——**收窄失败会抛
     * {@code ClassCastException}（响亮），而不是被默认值悄悄吞掉**。
     */
    /**
     * 盾失效判定，转调物品侧（上游 {@code self().getItem().canDisableShield(self(), shield, entity, attacker)}）。
     *
     * <p>要点：{@code getItem()} 返回的是原版 {@code Item}，它本身没有这个方法——上游靠
     * interface injection 让 {@code Item} implements {@code IForgeItem}，那条 {@code default} 才解析得到。
     * 所以这里按 {@link IForgeItem} 转型调用，不按 {@code class_1792} 自己的成员名找。
     */
    default boolean canDisableShield(class_1799 shield, class_1309 entity, class_1309 attacker) {
        return ((IForgeItem) (Object) self().method_26204()).canDisableShield(self(), shield, entity, attacker);
    }

    default int getBurnTime(class_3956<?> recipeType) {
        class_1799 stack = self();
        class_1792 item = stack.method_7909();
        return ((IForgeItem) (Object) item).getBurnTime(stack, recipeType);
    }
}
