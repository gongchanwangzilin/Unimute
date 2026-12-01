package net.minecraftforge.common.crafting;

import net.minecraft.class_1263;
import net.minecraft.class_1860;

/**
 * 有宽高的有序配方（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口）。
 *
 * <p>形状：{@code extends Recipe<T>}，只加两个抽象访问器 {@link #getRecipeWidth()}、{@link #getRecipeHeight()}。
 * 模组用它把「3×3 里占 2×2」这类摆放信息给到配方书/JEI，所以这两个数字必须来自配方自己，
 * 不能由我们按格子数猜。
 */
public interface IShapedRecipe<T extends class_1263> extends class_1860<T> {

    int getRecipeWidth();

    int getRecipeHeight();
}
