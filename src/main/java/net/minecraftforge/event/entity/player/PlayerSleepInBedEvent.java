package net.minecraftforge.event.entity.player;

import java.util.Optional;
import net.minecraft.class_1657;
import net.minecraft.class_1657;
import net.minecraft.class_2338;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerSleepInBedEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class PlayerSleepInBedEvent extends PlayerEvent
{
    private class_1657.class_1658 result = null;
    private final Optional<class_2338> pos;

    public PlayerSleepInBedEvent(class_1657 player, Optional<class_2338> pos)
    {
        super(player);
        this.pos = pos;
    }

    public class_1657.class_1658 getResultStatus()
    {
        return result;
    }

    public void setResult(class_1657.class_1658 result)
    {
        this.result = result;
    }

    public class_2338 getPos()
    {
        return pos.orElse(null);
    }

    public Optional<class_2338> getOptionalPos() {
        return pos;
    }

}
