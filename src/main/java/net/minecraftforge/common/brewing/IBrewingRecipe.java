package net.minecraftforge.common.brewing;

import net.minecraft.class_1799;

/**
 * 一条酿造配方（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.common.brewing.IBrewingRecipe}）。
 *
 * <p>上游形状（{@code javap -p -s} 原文）：{@code public interface IBrewingRecipe}，**没有 {@code extends}**，
 * 三个抽象方法 {@code isInput(ItemStack)}、{@code isIngredient(ItemStack)}、{@code getOutput(ItemStack, ItemStack)}。
 *
 * <p><b>谁消费它</b>：{@code BrewingRecipeRegistry} 在酿造台的每次 tick 里对已登记配方逐个问这三句；
 * 模组实现这个接口来做自定义酿造。
 */
public interface IBrewingRecipe {

    /** 这个物品能不能放在底槽（被酿造的那一格）。 */
    boolean isInput(class_1799 input);

    /** 这个物品能不能放在上槽（作为配料的那个）。 */
    boolean isIngredient(class_1799 ingredient);

    /** 结合结果；不成立时上游的约定是返回空栈（见 {@link BrewingRecipe#getOutput}）。 */
    class_1799 getOutput(class_1799 input, class_1799 ingredient);
}
