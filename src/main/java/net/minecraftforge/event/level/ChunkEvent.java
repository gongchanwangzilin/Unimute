package net.minecraftforge.event.level;

import net.minecraft.class_1936;
import net.minecraft.class_1937;
import net.minecraft.class_1937;
import net.minecraft.class_1937;
import net.minecraft.class_1937;
import net.minecraft.class_2791;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ChunkEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ChunkEvent extends LevelEvent
{
    private final class_2791 chunk;

    public ChunkEvent(class_2791 chunk)
    {
        super(unresolvedChunkLevel());
        this.chunk = chunk;
    }

    private static class_1937 unresolvedChunkLevel()
    {
        throw new UnsupportedOperationException(
                "EVENT_CHUNK_LEVEL_UNRESOLVED: 上游 ChunkEvent(ChunkAccess) 走 chunk.getWorldForge()，"
                        + "那是 Forge 给 ChunkAccess 打的扩展方法，我们的 intermediary 镜像里没有；"
                        + "宿主派发区块事件时请用带 Level 的两参构造器。");
    }

    public ChunkEvent(class_2791 chunk, class_1936 level)
    {
        super(level);
        this.chunk = chunk;
    }

    public class_2791 getChunk()
    {
        return chunk;
    }

    public static class Load extends ChunkEvent
    {
        private final boolean newChunk;

        public Load(class_2791 chunk, boolean newChunk)
        {
            super(chunk);
            this.newChunk = newChunk;
        }

        public boolean isNewChunk()
        {
            return newChunk;
        }
    }

    public static class Unload extends ChunkEvent
    {
        public Unload(class_2791 chunk)
        {
            super(chunk);
        }
    }
}
