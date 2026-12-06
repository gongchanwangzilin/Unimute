package net.minecraftforge.common.brewing;

import net.minecraft.class_1799;
import net.minecraft.class_1856;

/**
 * 「底物 + 配料 → 产物」的三元组配方（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.brewing.BrewingRecipe}）。
 *
 * <p>上游形状（{@code javap -p -s} 原文）：{@code public class BrewingRecipe implements IBrewingRecipe}，
 * 三个 final 字段（{@code input}/{@code ingredient}/{@code output}），构造器
 * {@code (Ingredient, Ingredient, ItemStack)}，加 {@link IBrewingRecipe} 的三个方法与三个取值器
 * {@code getInput()}、{@code getIngredient()}、{@code getOutput()}。
 *
 * <p>语义逐条照 47.4.28 {@code javap -p -c}：
 * <ul>
 *   <li>{@code isInput(stack)} 就是 {@code input.test(stack)}；</li>
 *   <li>{@code isIngredient(stack)} 就是 {@code ingredient.test(stack)}；</li>
 *   <li>{@code getOutput(input, ingredient)} 在**两者都匹配**时返回 {@code getOutput().copy()}——
 *       是复制，不是那一份原件（上游 {@code m_41777_} = {@code ItemStack#copy}）；
 *       任一不匹配返回 {@code ItemStack.EMPTY}。</li>
 * </ul>
 */
public class BrewingRecipe implements IBrewingRecipe {

    private final class_1856 input;

    private final class_1856 ingredient;

    private final class_1799 output;

    public BrewingRecipe(class_1856 input, class_1856 ingredient, class_1799 output) {
        this.input = input;
        this.ingredient = ingredient;
        this.output = output;
    }

    @Override
    public boolean isInput(class_1799 stack) {
        return input.method_8093(stack);
    }

    @Override
    public boolean isIngredient(class_1799 stack) {
        return ingredient.method_8093(stack);
    }

    @Override
    public class_1799 getOutput(class_1799 inputStack, class_1799 ingredientStack) {
        if (isInput(inputStack) && isIngredient(ingredientStack)) {
            return getOutput().method_7972();
        }
        return class_1799.field_8037;
    }

    /** 底物原料。 */
    public class_1856 getInput() {
        return input;
    }

    /** 配料原料。 */
    public class_1856 getIngredient() {
        return ingredient;
    }

    /** 产物（不是副本：需要可变的那份时上游在 {@code getOutput(ItemStack, ItemStack)} 里复制）。 */
    public class_1799 getOutput() {
        return output;
    }
}
