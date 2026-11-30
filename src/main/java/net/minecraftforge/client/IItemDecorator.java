package net.minecraftforge.client;

import net.minecraft.class_1799;
import net.minecraft.class_327;
import net.minecraft.class_332;

/**
 * 物品格子上的额外绘制（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.client.IItemDecorator}）。
 *
 * <p>上游原文：{@code boolean render(GuiGraphics, Font, ItemStack, int xOffset, int yOffset)}，
 * 在原版画完耐久条与数量之后调用；返回 {@code true} 表示它改过渲染状态、需要给下一条装饰重置。
 * 语料在 {@code <clinit>} 里引用这个类型 4 次（模组把它登记到 {@code RegisterItemDecorationsEvent}），
 * 所以类型与那条抽象方法都是必须存在的。
 */
public interface IItemDecorator {

    boolean render(class_332 guiGraphics, class_327 font, class_1799 stack, int xOffset, int yOffset);
}
