package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1267;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 DifficultyChangeEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class DifficultyChangeEvent extends Event
{
    private final class_1267 difficulty;
    private final class_1267 oldDifficulty;

    public DifficultyChangeEvent(class_1267 difficulty, class_1267 oldDifficulty)
    {
        this.difficulty = difficulty;
        this.oldDifficulty = oldDifficulty;
    }

    public class_1267 getDifficulty()
    {
        return difficulty;
    }

    public class_1267 getOldDifficulty()
    {
        return oldDifficulty;
    }
}
