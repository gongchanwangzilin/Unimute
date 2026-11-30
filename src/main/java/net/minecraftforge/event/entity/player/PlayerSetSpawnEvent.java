package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1657;
import net.minecraft.class_1937;
import net.minecraft.class_2338;
import net.minecraft.class_5321;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerSetSpawnEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class PlayerSetSpawnEvent extends PlayerEvent
{
    private final class_5321<class_1937> spawnLevel;
    private final boolean forced;
    private final class_2338 newSpawn;

    public PlayerSetSpawnEvent(class_1657 player, class_5321<class_1937> spawnLevel, class_2338 newSpawn, boolean forced)
    {
        super(player);
        this.spawnLevel = spawnLevel;
        this.newSpawn = newSpawn;
        this.forced = forced;
    }

    public boolean isForced()
    {
        return forced;
    }

    public class_2338 getNewSpawn()
    {
        return newSpawn;
    }

    public class_5321<class_1937> getSpawnLevel()
    {
        return spawnLevel;
    }
}
