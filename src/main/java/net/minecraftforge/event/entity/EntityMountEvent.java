package net.minecraftforge.event.entity;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1297;
import net.minecraft.class_1937;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EntityMountEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class EntityMountEvent extends EntityEvent
{

    private final class_1297 entityMounting;
    private final class_1297 entityBeingMounted;
    private final class_1937 level;

    private final boolean isMounting;

    public EntityMountEvent(class_1297 entityMounting, class_1297 entityBeingMounted, class_1937 level, boolean isMounting)
    {
        super(entityMounting);
        this.entityMounting = entityMounting;
        this.entityBeingMounted = entityBeingMounted;
        this.level = level;
        this.isMounting = isMounting;
    }

    public boolean isMounting()
    {
        return isMounting;
    }

    public boolean isDismounting()
    {
        return !isMounting;
    }

    public class_1297 getEntityMounting()
    {
        return entityMounting;
    }

    public class_1297 getEntityBeingMounted()
    {
        return entityBeingMounted;
    }

    public class_1937 getLevel()
    {
        return level;
    }
}
