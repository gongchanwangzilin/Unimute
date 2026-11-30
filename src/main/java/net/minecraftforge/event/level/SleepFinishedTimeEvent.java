package net.minecraftforge.event.level;

import net.minecraft.class_3218;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 SleepFinishedTimeEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class SleepFinishedTimeEvent extends LevelEvent
{
    private long newTime;
    private final long minTime;

    public SleepFinishedTimeEvent(class_3218 level, long newTime, long minTime)
    {
        super(level);
        this.newTime = newTime;
        this.minTime = minTime;
    }

    public long getNewTime()
    {
        return newTime;
    }

    public boolean setTimeAddition(long newTimeIn)
    {
        if (minTime > newTimeIn)
            return false;
        this.newTime = newTimeIn;
        return true;
    }
}
