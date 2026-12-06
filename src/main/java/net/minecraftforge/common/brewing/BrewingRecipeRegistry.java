package net.minecraftforge.common.brewing;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.class_1799;
import net.minecraft.class_1856;
import net.minecraft.class_2371;

/**
 * 酿造配方登记表（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.brewing.BrewingRecipeRegistry}）。
 *
 * <p>上游形状（{@code javap -p -s} 原文）：{@code public class BrewingRecipeRegistry}，一个私有静态
 * {@code List<IBrewingRecipe> recipes}，无参构造器（上游也没有实例语义，只是没写成 final），
 * 九个静态方法：三个 {@code addRecipe} 形态（其中原料三元组那个就是 new 一个 {@link BrewingRecipe} 再委托）、
 * {@code getOutput}、{@code hasOutput}、{@code canBrew}、{@code brewPotions}、{@code isValidIngredient}、
 * {@code isValidInput}、{@code getRecipes}。
 *
 * <p><b>静态初始化里那一条不能省</b>：上游 {@code <clinit>} 的第一件事是
 * {@code addRecipe(new VanillaBrewingRecipe())}。少了它，模组调 {@code isValidInput} 对药水会恒为 false、
 * {@code getRecipes()} 会少一条——**静默错**，不是「少个功能」。所以这里照上游注册。
 *
 * <p>其余语义逐条照 47.4.28 {@code javap -p -c}：
 * <ul>
 *   <li>{@code getOutput(input, ingredient)}：输入为空/数量不为 1、或配料为空 → {@code ItemStack.EMPTY}；
 *       否则按登记顺序找第一条给出非空结果的配方；都没有 → {@code ItemStack.EMPTY}；</li>
 *   <li>{@code canBrew(items, ingredient, slots)}：配料为空 → false；否则遍历 {@code slots} 里每一格，
 *       任一格与配料能出结果 → true；</li>
 *   <li>{@code brewPotions(items, ingredient, slots)}：遍历 {@code slots}，把每一格替换成
 *       {@code getOutput} 的非空结果（空结果不动那一格）；</li>
 *   <li>{@code getRecipes()} 返回**不可变视图**（上游 {@code Collections.unmodifiableList}）。</li>
 * </ul>
 */
public class BrewingRecipeRegistry {

    private static final List<IBrewingRecipe> recipes = new ArrayList<>();

    public BrewingRecipeRegistry() {
    }

    /** 用「原料三元组」登记（上游就是 new 一个 {@link BrewingRecipe} 再委托给下面的方法）。 */
    public static boolean addRecipe(class_1856 input, class_1856 ingredient, class_1799 output) {
        return addRecipe(new BrewingRecipe(input, ingredient, output));
    }

    /** 登记一条自定义配方；返回值就是 {@code List#add} 的结果（恒为 true）。 */
    public static boolean addRecipe(IBrewingRecipe recipe) {
        return recipes.add(recipe);
    }

    /** 输入 + 配料 → 产物；不成立给 {@code ItemStack.EMPTY}。 */
    public static class_1799 getOutput(class_1799 input, class_1799 ingredient) {
        if (input.method_7960() || input.method_7947() != 1) {
            return class_1799.field_8037;
        }
        if (ingredient.method_7960()) {
            return class_1799.field_8037;
        }
        for (IBrewingRecipe recipe : recipes) {
            class_1799 output = recipe.getOutput(input, ingredient);
            if (!output.method_7960()) {
                return output;
            }
        }
        return class_1799.field_8037;
    }

    /** 这两者能不能出结果。 */
    public static boolean hasOutput(class_1799 input, class_1799 ingredient) {
        return !getOutput(input, ingredient).method_7960();
    }

    /** 给定格子里有没有能跟这个配料配出结果的。 */
    public static boolean canBrew(class_2371<class_1799> items, class_1799 ingredient, int[] slots) {
        if (ingredient.method_7960()) {
            return false;
        }
        for (int slot : slots) {
            if (hasOutput(items.get(slot), ingredient)) {
                return true;
            }
        }
        return false;
    }

    /** 把能出结果的格子逐个替换成产物（空结果不动）。 */
    public static void brewPotions(class_2371<class_1799> items, class_1799 ingredient, int[] slots) {
        for (int slot : slots) {
            class_1799 output = getOutput(items.get(slot), ingredient);
            if (!output.method_7960()) {
                items.set(slot, output);
            }
        }
    }

    /** 是不是已知的酿造材料。 */
    public static boolean isValidIngredient(class_1799 stack) {
        if (stack.method_7960()) {
            return false;
        }
        for (IBrewingRecipe recipe : recipes) {
            if (recipe.isIngredient(stack)) {
                return true;
            }
        }
        return false;
    }

    /** 能不能当被酿造的那一格（空栈直接 false，与 {@code isValidIngredient} 的空判据不同——上游如此）。 */
    public static boolean isValidInput(class_1799 stack) {
        for (IBrewingRecipe recipe : recipes) {
            if (recipe.isInput(stack)) {
                return true;
            }
        }
        return false;
    }

    /** 全部已登记配方的不可变视图。 */
    public static List<IBrewingRecipe> getRecipes() {
        return Collections.unmodifiableList(recipes);
    }

    static {
        addRecipe(new VanillaBrewingRecipe());
    }
}
