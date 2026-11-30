package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1282;
import net.minecraft.class_1309;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingDeathEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class LivingDeathEvent extends LivingEvent
{
    private final class_1282 source;
    public LivingDeathEvent(class_1309 entity, class_1282 source)
    {
        super(entity);
        this.source = source;
    }

    public class_1282 getSource()
    {
        return source;
    }
}
