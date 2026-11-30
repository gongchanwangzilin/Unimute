package net.minecraftforge.event.entity.living;

import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.eventbus.api.Event.HasResult;
import net.minecraft.class_1309;
import net.minecraft.class_1642;
import net.minecraft.class_1937;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ZombieEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ZombieEvent extends EntityEvent {
    private final class_1642 zombie;

    public ZombieEvent(class_1642 zombie)
    {
        super(zombie);
        this.zombie = zombie;
    }

    @Override
    public class_1642 getEntity()
    {
        return this.zombie;
    }

    @HasResult
    public static class SummonAidEvent extends ZombieEvent {
        private class_1642 customSummonedAid;

        private final class_1937 level;
        private final int x;
        private final int y;
        private final int z;
        private final class_1309 attacker;
        private final double summonChance;

        public SummonAidEvent(class_1642 zombie, class_1937 level, int x, int y, int z, class_1309 attacker, double summonChance)
        {
            super(zombie);
            this.level = level;
            this.x = x;
            this.y = y;
            this.z = z;
            this.attacker = attacker;
            this.summonChance = summonChance;
        }

        public class_1642 getCustomSummonedAid() { return customSummonedAid; }
        public void setCustomSummonedAid(class_1642 customSummonedAid) { this.customSummonedAid = customSummonedAid; }
        public class_1937 getLevel() { return level; }
        public int getX() { return x; }
        public int getY() { return y; }
        public int getZ() { return z; }
        public class_1309 getAttacker() { return attacker; }
        public double getSummonChance() { return summonChance; }
    }
}
