package net.minecraftforge.event.level;

import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_3193;
import net.minecraft.class_3218;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ChunkTicketLevelUpdatedEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ChunkTicketLevelUpdatedEvent extends Event
{
    private final class_3218 level;
    private final long chunkPos;
    private final int oldTicketLevel;
    private final int newTicketLevel;
    private final class_3193 chunkHolder;

    public ChunkTicketLevelUpdatedEvent(class_3218 level, long chunkPos, int oldTicketLevel, int newTicketLevel, class_3193 chunkHolder)
    {
        this.level = level;
        this.chunkPos = chunkPos;
        this.oldTicketLevel = oldTicketLevel;
        this.newTicketLevel = newTicketLevel;
        this.chunkHolder = chunkHolder;
    }

    public class_3218 getLevel()
    {
        return this.level;
    }

    public long getChunkPos()
    {
        return this.chunkPos;
    }

    public int getOldTicketLevel()
    {
        return this.oldTicketLevel;
    }

    public int getNewTicketLevel()
    {
        return this.newTicketLevel;
    }

    public class_3193 getChunkHolder()
    {
        return this.chunkHolder;
    }
}
