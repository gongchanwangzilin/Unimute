package net.minecraftforge.event.entity.item;

import net.minecraftforge.event.entity.EntityEvent;
import net.minecraft.class_1542;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ItemEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ItemEvent extends EntityEvent
{
    private final class_1542 itemEntity;

    public ItemEvent(class_1542 itemEntity)
    {
        super(itemEntity);
        this.itemEntity = itemEntity;
    }

    @Override
    public class_1542 getEntity()
    {
        return itemEntity;
    }
}
