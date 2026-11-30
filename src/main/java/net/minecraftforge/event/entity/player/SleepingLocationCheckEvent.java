package net.minecraftforge.event.entity.player;

import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.eventbus.api.Event.HasResult;
import net.minecraft.class_1309;
import net.minecraft.class_2338;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 SleepingLocationCheckEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@HasResult
public class SleepingLocationCheckEvent extends LivingEvent
{

    private final class_2338 sleepingLocation;

    public SleepingLocationCheckEvent(class_1309 player, class_2338 sleepingLocation)
    {
        super(player);
        this.sleepingLocation = sleepingLocation;
    }

    public class_2338 getSleepingLocation()
    {
        return sleepingLocation;
    }
}
