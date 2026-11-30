package net.minecraftforge.event.level;

import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1923;
import net.minecraft.class_2818;
import net.minecraft.class_3218;
import net.minecraft.class_3222;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ChunkWatchEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ChunkWatchEvent extends Event
{
    private final class_3218 level;
    private final class_3222 player;
    private final class_1923 pos;

    public ChunkWatchEvent(class_3222 player, class_1923 pos, class_3218 level)
    {
        this.player = player;
        this.pos = pos;
        this.level = level;
    }

    public class_3222 getPlayer()
    {
        return this.player;
    }

    public class_1923 getPos()
    {
        return this.pos;
    }

    public class_3218 getLevel()
    {
        return this.level;
    }

    public static class Watch extends ChunkWatchEvent
    {
        private final class_2818 chunk;

        public Watch(class_3222 player, class_2818 chunk, class_3218 level)
        {
            super(player, chunk.method_12004(), level);
            this.chunk = chunk;
        }

        public class_2818 getChunk()
        {
            return this.chunk;
        }
    }

    public static class UnWatch extends ChunkWatchEvent
    {
        public UnWatch(class_3222 player, class_1923 pos, class_3218 level) {super(player, pos, level);}
    }
}
