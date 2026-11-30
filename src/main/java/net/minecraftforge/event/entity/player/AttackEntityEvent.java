package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1297;
import net.minecraft.class_1657;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 AttackEntityEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class AttackEntityEvent extends PlayerEvent
{
    private final class_1297 target;
    public AttackEntityEvent(class_1657 player, class_1297 target)
    {
        super(player);
        this.target = target;
    }

    public class_1297 getTarget()
    {
        return target;
    }
}
