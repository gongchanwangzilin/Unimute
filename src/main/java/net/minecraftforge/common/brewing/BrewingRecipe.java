package net.minecraftforge.common.brewing;

import java.util.Objects;
import net.minecraft.class_1799;
import net.minecraft.class_1856;

/**
 * 一条「输入 + 材料 → 结果」的酿造配方（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.brewing.BrewingRecipe}，成员面取自
 * {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p -s}：三个字段、一个构造器、六个公开方法）。
 *
 * <p><b>命名空间</b>：intermediary。{@code Ingredient} = {@code class_1856}、{@code ItemStack} = {@code class_1799}；
 * {@code Ingredient#test} 的中间名是 {@code method_8093}、{@code ItemStack#copy} 是 {@code method_7972}、
 * 空栈常量是 {@code field_8037}——都经 {@code libs/maps/mojmap-intermediary-*.tiny} 反查，没从上游 javap 抄。
 *
 * <p><b>两个 {@code getOutput} 的差别是上游原样</b>（字节码逐条对着写的，不是我们的口味）：
 * 无参那个返回<b>字段本身</b>（共享，改它等于改配方），带参那个在匹配时返回 {@code copy()}、
 * 不匹配时返回空栈。谁拿它去写结果槽都应该用带参那个。
 */
public class BrewingRecipe implements IBrewingRecipe {

    private final class_1856 input;
    private final class_1856 ingredient;
    private final class_1799 output;

    public BrewingRecipe(class_1856 input, class_1856 ingredient, class_1799 output) {
        this.input = Objects.requireNonNull(input, "input");
        this.ingredient = Objects.requireNonNull(ingredient, "ingredient");
        this.output = Objects.requireNonNull(output, "output");
    }

    @Override
    public boolean isInput(class_1799 test) {
        return input.method_8093(test);
    }

    /**
     * 输入与材料都匹配时给结果的副本，否则给空栈（上游 {@code getOutput(ItemStack, ItemStack)}）。
     *
     * <p>「副本」不是我们的加工：上游字节码在匹配分支里调的正是 {@code ItemStack.m_41777_}（{@code copy}），
     * 不匹配分支取的是空栈常量。少这一次复制，酿造出来的每一瓶都共享同一份实例。
     */
    @Override
    public class_1799 getOutput(class_1799 input, class_1799 ingredient) {
        return isInput(input) && isIngredient(ingredient) ? getOutput().method_7972() : class_1799.field_8037;
    }

    public class_1856 getInput() {
        return input;
    }

    public class_1856 getIngredient() {
        return ingredient;
    }

    /** 配方登记的那一份结果栈<b>本身</b>，不是副本——与 {@link #getOutput(class_1799, class_1799)} 不同。 */
    public class_1799 getOutput() {
        return output;
    }

    @Override
    public boolean isIngredient(class_1799 test) {
        return ingredient.method_8093(test);
    }
}
