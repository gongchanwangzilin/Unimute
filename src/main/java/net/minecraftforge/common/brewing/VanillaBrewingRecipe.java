package net.minecraftforge.common.brewing;

import net.minecraft.class_1792;
import net.minecraft.class_1799;
import net.minecraft.class_1802;
import net.minecraft.class_1845;

/**
 * 原版酿造规则的包装（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.brewing.VanillaBrewingRecipe}）。
 *
 * <p>上游形状（{@code javap -p -s} 原文）：{@code public class VanillaBrewingRecipe implements IBrewingRecipe}，
 * 无参构造器 + 三个覆写方法，没有字段、没有额外的公开面。
 *
 * <p>语义逐条照 47.4.28 {@code javap -p -c}：
 * <ul>
 *   <li>{@code isInput}：是瓶类物品（药水 / 喷溅药水 / 滞留药水 / 玻璃瓶）之一——上游是四个
 *       {@code Items} 常量的同一性比较，任一相等即为真；</li>
 *   <li>{@code isIngredient}：直接转调原版 {@code PotionBrewing.isIngredient(ItemStack)}；</li>
 *   <li>{@code getOutput}：任一栈为空、或配料不是酿造材料 → {@code ItemStack.EMPTY}；
 *       否则调原版 {@code PotionBrewing.mix(ingredient, input)}，**返回的栈与入参输入同一实例时也回
 *       {@code ItemStack.EMPTY}**（原版用「没变就还是那一份」表达「这次不成立」）。</li>
 * </ul>
 */
public class VanillaBrewingRecipe implements IBrewingRecipe {

    @Override
    public boolean isInput(class_1799 stack) {
        class_1792 item = stack.method_7909();
        return item == class_1802.field_8574
                || item == class_1802.field_8436
                || item == class_1802.field_8150
                || item == class_1802.field_8469;
    }

    @Override
    public boolean isIngredient(class_1799 stack) {
        return class_1845.method_8077(stack);
    }

    @Override
    public class_1799 getOutput(class_1799 input, class_1799 ingredient) {
        if (input.method_7960() || ingredient.method_7960()) {
            return class_1799.field_8037;
        }
        if (!isIngredient(ingredient)) {
            return class_1799.field_8037;
        }
        class_1799 mixed = class_1845.method_8078(ingredient, input);
        if (mixed == input) {
            return class_1799.field_8037;
        }
        return mixed;
    }
}
