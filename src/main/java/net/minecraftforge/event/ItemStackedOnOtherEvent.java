package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1657;
import net.minecraft.class_1735;
import net.minecraft.class_1799;
import net.minecraft.class_5536;
import net.minecraft.class_5630;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ItemStackedOnOtherEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class ItemStackedOnOtherEvent extends Event
{
    private final class_1799 carriedItem;
    private final class_1799 stackedOnItem;
    private final class_1735 slot;
    private final class_5536 action;
    private final class_1657 player;
    private final class_5630 carriedSlotAccess;

    public ItemStackedOnOtherEvent(class_1799 carriedItem, class_1799 stackedOnItem, class_1735 slot, class_5536 action, class_1657 player, class_5630 carriedSlotAccess)
    {
        this.carriedItem = carriedItem;
        this.stackedOnItem = stackedOnItem;
        this.slot = slot;
        this.action = action;
        this.player = player;
        this.carriedSlotAccess = carriedSlotAccess;
    }

    public class_1799 getCarriedItem()
    {
        return carriedItem;
    }

    public class_1799 getStackedOnItem()
    {
        return stackedOnItem;
    }

    public class_1735 getSlot()
    {
        return slot;
    }

    public class_5536 getClickAction()
    {
        return action;
    }

    public class_1657 getPlayer()
    {
        return player;
    }

    public class_5630 getCarriedSlotAccess()
    {
        return carriedSlotAccess;
    }
}
