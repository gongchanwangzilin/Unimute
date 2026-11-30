package net.minecraftforge.event.entity;

import net.minecraftforge.eventbus.api.Event.HasResult;
import net.minecraft.class_1297;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EntityMobGriefingEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@HasResult
public class EntityMobGriefingEvent extends EntityEvent
{
    public EntityMobGriefingEvent(class_1297 entity)
    {
        super(entity);
    }
}
