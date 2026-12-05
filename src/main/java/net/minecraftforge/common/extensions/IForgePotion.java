package net.minecraftforge.common.extensions;

import net.minecraft.class_1799;
import net.minecraft.class_1842;
import net.minecraft.class_1844;

/**
 * Forge 给 {@code Potion} 加的扩展接口（对标 Forge 47.4.28
 * {@code net.minecraftforge.common.extensions.IForgePotion}）。
 *
 * <p><b>为什么这个接口必须存在</b>：注入表把 {@code net.minecraft.class_1842}（{@code Potion}）与这里对上。
 * 原版判断「药水瓶要不要附魔光效」只认「是不是药水」，Forge 让 {@code Potion} 自己回答——模组的自定义药水
 * 因此能让药水瓶发紫光。缺它，药水瓶渲染那条路径会在类加载时 {@code NoClassDefFoundError}。
 *
 * <p><b>依据</b>：上游 sources（{@code forge-1.20.1-47.4.28-sources.jar}，只作阅读依据）；
 * 类名/成员名经 {@code libs/maps} 的 Tiny 表机械翻成 intermediary，并按真实类型编译校验。
 *
 * <p><b>语义照上游</b>：{@code isFoil(stack)} = 「这个栈上的自定义效果清单不是空的」——
 * 转调 {@code PotionUtils.getCustomEffects(stack)}，**不在这里重算效果表**。
 * 上游注释另写明：带药水的箭、以及已经附魔的物品不走这里（那是调用方的分支）。
 *
 * <p><b>会抛的成员</b>：无。
 */
public interface IForgePotion {

    /** 上游 {@code private Potion self()}：{@code (Potion)this}。 */
    @SuppressWarnings("unchecked")
    private class_1842 self() {
        return (class_1842) (Object) this;
    }

    /**
     * 这瓶药水要不要显示成附魔光效：栈上有自定义效果就要。
     */
    default boolean isFoil(class_1799 stack) {
        return !class_1844.method_8067(stack).isEmpty();
    }
}
