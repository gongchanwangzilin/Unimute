package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_3222;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PermissionsChangedEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class PermissionsChangedEvent extends PlayerEvent
{
    private final int newLevel;
    private final int oldLevel;

    public PermissionsChangedEvent(class_3222 player, int newLevel, int oldLevel)
    {
        super(player);
        this.oldLevel = oldLevel;
        this.newLevel = newLevel;
    }

    public int getNewLevel()
    {
        return newLevel;
    }

    public int getOldLevel()
    {
        return oldLevel;
    }
}
