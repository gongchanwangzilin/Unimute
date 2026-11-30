package net.minecraftforge.event.entity.player;

import java.util.List;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1836;
import net.minecraft.class_2561;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ItemTooltipEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ItemTooltipEvent extends PlayerEvent
{
    private final class_1836 flags;
    private final class_1799 itemStack;
    private final List<class_2561> toolTip;

    public ItemTooltipEvent(class_1799 itemStack, class_1657 player, List<class_2561> list, class_1836 flags)
    {
        super(player);
        this.itemStack = itemStack;
        this.toolTip = list;
        this.flags = flags;
    }

    public class_1836 getFlags()
    {
        return flags;
    }

    public class_1799 getItemStack()
    {
        return itemStack;
    }

    public List<class_2561> getToolTip()
    {
        return toolTip;
    }

    @Override
    public class_1657 getEntity()
    {
        return super.getEntity();
    }
}
