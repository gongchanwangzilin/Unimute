package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.Event.Result;
import net.minecraft.class_1657;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerSpawnPhantomsEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Event.HasResult
public class PlayerSpawnPhantomsEvent extends PlayerEvent
{
    private int phantomsToSpawn;

    public PlayerSpawnPhantomsEvent(class_1657 player, int phantomsToSpawn)
    {
        super(player);
        this.phantomsToSpawn = phantomsToSpawn;
    }

    public int getPhantomsToSpawn()
    {
        return phantomsToSpawn;
    }

    public void setPhantomsToSpawn(int phantomsToSpawn)
    {
        this.phantomsToSpawn = phantomsToSpawn;
    }

    @Override
    public void setResult(Result result)
    {
        super.setResult(result);
    }
}
