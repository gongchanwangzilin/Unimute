package net.minecraftforge.event.entity;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1297;
import net.minecraft.class_1937;
import net.minecraft.class_5321;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EntityTravelToDimensionEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class EntityTravelToDimensionEvent extends EntityEvent
{
    private final class_5321<class_1937> dimension;

    public EntityTravelToDimensionEvent(class_1297 entity, class_5321<class_1937> dimension)
    {
        super(entity);
        this.dimension = dimension;
    }

    public class_5321<class_1937> getDimension()
    {
        return dimension;
    }
}
