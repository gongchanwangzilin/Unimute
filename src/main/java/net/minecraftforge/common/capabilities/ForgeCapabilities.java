package net.minecraftforge.common.capabilities;

import net.minecraftforge.energy.IEnergyStorage;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandlerItem;
import net.minecraftforge.items.IItemHandler;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.ForgeCapabilities}。
 *
 * <p>四族能力各**只有一份实例**，且与 {@link CapabilityManager#get(CapabilityToken)} 拿到的是同一份
 * ——模组拿 {@code capability == ForgeCapabilities.ITEM_HANDLER} 判断身份，两份实例会让所有判断走空分支。
 * create 侧引用面：{@code ITEM_HANDLER} 34 次、{@code FLUID_HANDLER} 24 次、{@code FLUID_HANDLER_ITEM} 8 次。
 *
 * <p>短名（{@code "item_handler"} 等）只用于 {@code getName()} 与台账里的可读输出；<b>身份判据是实例本身</b>，
 * 不是这个名字——所以名字与上游一字不差并不构成契约，实例唯一才构成契约。
 */
public class ForgeCapabilities {

    /** 能量存储。 */
    public static final Capability<IEnergyStorage> ENERGY =
            register("energy", "net.minecraftforge.energy.IEnergyStorage");

    /** 流体容器（方块侧）。 */
    public static final Capability<IFluidHandler> FLUID_HANDLER =
            register("fluid_handler", "net.minecraftforge.fluids.capability.IFluidHandler");

    /** 流体容器（物品侧）。 */
    public static final Capability<IFluidHandlerItem> FLUID_HANDLER_ITEM =
            register("fluid_handler_item", "net.minecraftforge.fluids.capability.IFluidHandlerItem");

    /** 物品容器。 */
    public static final Capability<IItemHandler> ITEM_HANDLER =
            register("item_handler", "net.minecraftforge.items.IItemHandler");

    /** 上游有这个公开构造器（类不是工具类形态），照抄以免依赖「它一定是单例」这种假设。 */
    public ForgeCapabilities() {}

    private static <T> Capability<T> register(String name, String typeName) {
        return CapabilityManager.register(new Capability<>(name), typeName);
    }
}
