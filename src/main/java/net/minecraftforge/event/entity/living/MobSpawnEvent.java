package net.minecraftforge.event.entity.living;

import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.Event.HasResult;
import net.minecraft.class_1266;
import net.minecraft.class_1299;
import net.minecraft.class_1308;
import net.minecraft.class_1315;
import net.minecraft.class_1917;
import net.minecraft.class_2338;
import net.minecraft.class_2487;
import net.minecraft.class_3730;
import net.minecraft.class_5425;
import net.minecraft.class_5819;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 MobSpawnEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public abstract class MobSpawnEvent extends EntityEvent
{
    private final class_5425 level;
    private final double x;
    private final double y;
    private final double z;

    protected MobSpawnEvent(class_1308 mob, class_5425 level, double x, double y, double z)
    {
        super(mob);
        this.level = level;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    @Override
    public class_1308 getEntity()
    {
        return (class_1308) super.getEntity();
    }

    public class_5425 getLevel()
    {
        return this.level;
    }

    public double getX()
    {
        return this.x;
    }

    public double getY()
    {
        return this.y;
    }

    public double getZ()
    {
        return this.z;
    }

    @HasResult
    public static class SpawnPlacementCheck extends Event
    {
        private final class_1299<?> entityType;
        private final class_5425 level;
        private final class_3730 spawnType;
        private final class_2338 pos;
        private final class_5819 random;
        private final boolean defaultResult;

        public SpawnPlacementCheck(class_1299<?> entityType, class_5425 level, class_3730 spawnType, class_2338 pos, class_5819 random, boolean defaultResult)
        {
            this.entityType = entityType;
            this.level = level;
            this.spawnType = spawnType;
            this.pos = pos;
            this.random = random;
            this.defaultResult = defaultResult;
        }

        public class_1299<?> getEntityType()
        {
            return this.entityType;
        }

        public class_5425 getLevel()
        {
            return this.level;
        }

        public class_3730 getSpawnType()
        {
            return this.spawnType;
        }

        public class_2338 getPos()
        {
            return this.pos;
        }

        public class_5819 getRandom()
        {
            return this.random;
        }

        public boolean getDefaultResult()
        {
            return this.defaultResult;
        }
    }

    @HasResult
    public static class PositionCheck extends MobSpawnEvent
    {
        private final class_1917 spawner;
        private final class_3730 spawnType;

        public PositionCheck(class_1308 mob, class_5425 level, class_3730 spawnType, class_1917 spawner)
        {
            super(mob, level, mob.method_23317(), mob.method_23318(), mob.method_23321());
            this.spawnType = spawnType;
            this.spawner = spawner;
        }

        public class_1917 getSpawner()
        {
            return spawner;
        }

        public class_3730 getSpawnType()
        {
            return this.spawnType;
        }
    }

    @Cancelable
    public static class FinalizeSpawn extends MobSpawnEvent
    {
        private final class_3730 spawnType;
        private final class_1917 spawner;

        private class_1266 difficulty;
        private class_1315 spawnData;
        private class_2487 spawnTag;

        public FinalizeSpawn(class_1308 entity, class_5425 level, double x, double y, double z, class_1266 difficulty, class_3730 spawnType, class_1315 spawnData, class_2487 spawnTag, class_1917 spawner)
        {
            super(entity, level, x, y, z);
            this.difficulty = difficulty;
            this.spawnType = spawnType;
            this.spawnData = spawnData;
            this.spawnTag = spawnTag;
            this.spawner = spawner;
        }

        public class_1266 getDifficulty()
        {
            return this.difficulty;
        }

        public void setDifficulty(class_1266 inst)
        {
            this.difficulty = inst;
        }

        public class_3730 getSpawnType()
        {
            return this.spawnType;
        }

        public class_1315 getSpawnData()
        {
            return this.spawnData;
        }

        public void setSpawnData(class_1315 data)
        {
            this.spawnData = data;
        }

        public class_2487 getSpawnTag()
        {
            return this.spawnTag;
        }

        public void setSpawnTag(class_2487 tag)
        {
            this.spawnTag = tag;
        }

        public class_1917 getSpawner()
        {
            return spawner;
        }

        public void setSpawnCancelled(boolean cancel)
        {
            throw new UnsupportedOperationException(
                    "MOB_SPAWN_CANCEL_UNSUPPORTED: 上游把「取消生成」这个标记存在实体的 Forge 扩展字段上"
                            + "（Mob#setSpawnCancelled），我们的 intermediary 镜像里没有那个字段，也没有读它的生成管线；"
                            + "在这里返回值或静默记住它，都会让模组的取消变成「看起来生效、实际不生效」。"
                            + "要真支持，需要宿主在生成管线里给实体加一个可读的取消位。");
        }

        public boolean isSpawnCancelled()
        {
            throw new UnsupportedOperationException(
                    "MOB_SPAWN_CANCEL_UNSUPPORTED: 同 setSpawnCancelled —— 我们没有那个标记位，"
                            + "答 true/false 都是编的。");
        }
    }

    @HasResult
    public static class AllowDespawn extends MobSpawnEvent
    {
        public AllowDespawn(class_1308 mob, class_5425 level)
        {
            super(mob, level, mob.method_23317(), mob.method_23318(), mob.method_23321());
        }
    }

}
