package net.minecraftforge.event.entity.living;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityEvent;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1297;
import net.minecraft.class_1309;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class LivingEvent extends EntityEvent
{
    private final class_1309 livingEntity;

    public LivingEvent(class_1309 entity)
    {
        super(entity);
        livingEntity = entity;
    }

    @Override
    public class_1309 getEntity()
    {
        return livingEntity;
    }

    @Cancelable
    public static class LivingTickEvent extends LivingEvent
    {
        public LivingTickEvent(class_1309 e){ super(e); }
    }

    public static class LivingJumpEvent extends LivingEvent
    {
        public LivingJumpEvent(class_1309 e){ super(e); }
    }

    public static class LivingVisibilityEvent extends LivingEvent
    {
        private double visibilityModifier;
        private final class_1297 lookingEntity;

        public LivingVisibilityEvent(class_1309 livingEntity, class_1297 lookingEntity, double originalMultiplier)
        {
            super(livingEntity);
            this.visibilityModifier = originalMultiplier;
            this.lookingEntity = lookingEntity;
        }

        public void modifyVisibility(double mod)
        {
            visibilityModifier *= mod;
        }

        public double getVisibilityModifier()
        {
            return visibilityModifier;
        }

        public class_1297 getLookingEntity()
        {
            return lookingEntity;
        }
    }
}
