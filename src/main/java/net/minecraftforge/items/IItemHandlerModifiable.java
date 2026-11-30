package net.minecraftforge.items;

import net.minecraft.class_1799;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.items.IItemHandlerModifiable}。
 *
 * <p>在 {@link IItemHandler} 之上只加一个「直接覆盖某个槽」的写入口——上游 javap 原文就一个抽象成员
 * {@code setStackInSlot(int, ItemStack)}。create 在物品过滤、工具箱回填这些路径上都要它，
 * 缺了这条类型，那一族类在链接期就停在 {@code ItemStackHandler} 上。
 */
public interface IItemHandlerModifiable extends IItemHandler {

    /** 直接覆盖第 {@code slot} 个槽的内容（不改数量语义，也不做接受性判断）。 */
    void setStackInSlot(int slot, class_1799 stack);
}
