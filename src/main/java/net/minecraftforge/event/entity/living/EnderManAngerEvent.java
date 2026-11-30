package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1560;
import net.minecraft.class_1657;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EnderManAngerEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class EnderManAngerEvent extends LivingEvent
{
    private final class_1657 player;

    public EnderManAngerEvent(class_1560 enderman, class_1657 player)
    {
        super(enderman);
        this.player = player;
    }

    public class_1657 getPlayer()
    {
        return player;
    }

    @Override
    public class_1560 getEntity()
    {
        return (class_1560) super.getEntity();
    }
}
