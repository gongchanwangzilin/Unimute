package net.minecraftforge.fluids.capability;

import net.minecraft.class_1799;

/**
 * 物品形状的流体容器（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.fluids.capability.IFluidHandlerItem}）。
 *
 * <p>上游在 {@link IFluidHandler} 之上只加一条：{@link #getContainer()} 返回「装着这些流体的那个物品」。
 * create 侧引用 22 次（{@code getContainer}4 加六个继承成员），所以类型与这条成员都必须存在。
 */
public interface IFluidHandlerItem extends IFluidHandler {

    /** 当前这个容器的物品形态（上游返回一份 {@code ItemStack}，不是可变引用）。 */
    class_1799 getContainer();
}
