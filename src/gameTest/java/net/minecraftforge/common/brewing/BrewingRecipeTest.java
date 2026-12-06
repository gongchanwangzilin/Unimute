package net.minecraftforge.common.brewing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.class_1799;
import net.minecraft.class_1802;
import net.minecraft.class_1856;
import org.junit.jupiter.api.Test;

/**
 * {@code BrewingRecipe} 的判据是「两个栈都匹配才给结果，且结果是副本」——上游字节码逐条是这样写的。
 *
 * <p><b>为什么它在 {@code src/gameTest}</b>：要构造真的 {@code ItemStack}/{@code Ingredient}，
 * 而 {@code src/test} 的 classpath 按约定不带游戏 jar。
 *
 * <p><b>两个物品常量为什么是 {@code field_8550} 与 {@code field_8103}</b>：前者在本仓库
 * {@code SidedInvWrapper} 的注释里登记为 {@code Items.BUCKET}，后者在 {@code IForgeMobEffect} 里登记为
 * 那件通用解药。用它们而不是随手挑一个 {@code class_1802.field_*}，是因为 {@code Items.AIR} 造出来的栈是
 * 空栈，会让「匹配」那半条判据永远为假——那是「判据从上线起就没生效过」那种最贵的假绿。
 */
class BrewingRecipeTest {

    @Test
    void matchesOnlyWhenBothSidesMatchAndHandsOutACopy() {
        class_1799 potion = new class_1799(class_1802.field_8550);
        class_1799 material = new class_1799(class_1802.field_8103);
        class_1799 result = new class_1799(class_1802.field_8550, 3);

        BrewingRecipe recipe = new BrewingRecipe(class_1856.method_8101(potion),
                class_1856.method_8101(material), result);

        assertTrue(recipe.isInput(potion), "台上那瓶就是输入时应当认");
        assertTrue(recipe.isIngredient(material), "材料就是配方认的那件时应当认");

        class_1799 brewed = recipe.getOutput(potion, material);
        assertEquals(result, brewed, "两边都匹配时给的是配方结果");
        assertNotSame(result, brewed, "给的是副本：共享实例会让两个槽位指向同一份数量");

        assertSame(class_1799.field_8037, recipe.getOutput(material, potion),
                "输入不匹配时上游给的是空栈常量，不是 null、也不抛");
        assertSame(result, recipe.getOutput(), "无参 getOutput 返回字段本身（上游如此，调用方自己负责复制）");
    }
}
