package net.minecraftforge.event.entity;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1297;
import net.minecraft.class_1309;
import net.minecraft.class_1684;
import net.minecraft.class_239;
import net.minecraft.class_243;
import net.minecraft.class_3131;
import net.minecraft.class_3143;
import net.minecraft.class_3222;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 EntityTeleportEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class EntityTeleportEvent extends EntityEvent
{
    protected double targetX;
    protected double targetY;
    protected double targetZ;

    public EntityTeleportEvent(class_1297 entity, double targetX, double targetY, double targetZ) {
        super(entity);
        this.targetX = targetX;
        this.targetY = targetY;
        this.targetZ = targetZ;
    }

    public double getTargetX() { return targetX; }
    public void setTargetX(double targetX) { this.targetX = targetX; }
    public double getTargetY() { return targetY; }
    public void setTargetY(double targetY) { this.targetY = targetY; }
    public double getTargetZ() { return targetZ; }
    public void setTargetZ(double targetZ) { this.targetZ = targetZ; }
    public class_243 getTarget() { return new class_243(this.targetX, this.targetY, this.targetZ); }
    public double getPrevX() { return getEntity().method_23317(); }
    public double getPrevY() { return getEntity().method_23318(); }
    public double getPrevZ() { return getEntity().method_23321(); }
    public class_243 getPrev() { return getEntity().method_19538(); }

    @Cancelable
    public static class class_3143 extends EntityTeleportEvent
    {
        public class_3143(class_1297 entity, double targetX, double targetY, double targetZ)
        {
            super(entity, targetX, targetY, targetZ);
        }
    }

    @Cancelable
    public static class class_3131 extends EntityTeleportEvent
    {
        public class_3131(class_1297 entity, double targetX, double targetY, double targetZ)
        {
            super(entity, targetX, targetY, targetZ);
        }
    }

    @Cancelable
    public static class EnderEntity extends EntityTeleportEvent
    {
        private final class_1309 entityLiving;

        public EnderEntity(class_1309 entity, double targetX, double targetY, double targetZ)
        {
            super(entity, targetX, targetY, targetZ);
            this.entityLiving = entity;
        }

        public class_1309 getEntityLiving()
        {
            return entityLiving;
        }
    }

    @Cancelable
    public static class EnderPearl extends EntityTeleportEvent
    {
        private final class_3222 player;
        private final class_1684 pearlEntity;
        private float attackDamage;
        private final class_239 hitResult;

        public EnderPearl(class_3222 entity, double targetX, double targetY, double targetZ, class_1684 pearlEntity, float attackDamage, class_239 hitResult)
        {
            super(entity, targetX, targetY, targetZ);
            this.pearlEntity = pearlEntity;
            this.player = entity;
            this.attackDamage = attackDamage;
            this.hitResult = hitResult;
        }

        public class_1684 getPearlEntity()
        {
            return pearlEntity;
        }

        public class_3222 getPlayer()
        {
            return player;
        }

        public class_239 getHitResult()
        {
            return this.hitResult;
        }

        public float getAttackDamage()
        {
            return attackDamage;
        }

        public void setAttackDamage(float attackDamage)
        {
            this.attackDamage = attackDamage;
        }
    }

    @Cancelable
    public static class ChorusFruit extends EntityTeleportEvent
    {
        private final class_1309 entityLiving;

        public ChorusFruit(class_1309 entity, double targetX, double targetY, double targetZ)
        {
            super(entity, targetX, targetY, targetZ);
            this.entityLiving = entity;
        }

        public class_1309 getEntityLiving()
        {
            return entityLiving;
        }
    }
}
