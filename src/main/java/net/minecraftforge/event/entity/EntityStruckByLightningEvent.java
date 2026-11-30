package net.minecraftforge.event.entity;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1297;
import net.minecraft.class_1538;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EntityStruckByLightningEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@net.minecraftforge.eventbus.api.Cancelable
public class EntityStruckByLightningEvent extends EntityEvent
{
    private final class_1538 lightning;

    public EntityStruckByLightningEvent(class_1297 entity, class_1538 lightning)
    {
        super(entity);
        this.lightning = lightning;
    }

    public class_1538 getLightning()
    {
        return lightning;
    }
}
