package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event.HasResult;
import net.minecraft.class_1291;
import net.minecraft.class_1293;
import net.minecraft.class_1297;
import net.minecraft.class_1309;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 MobEffectEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class MobEffectEvent extends LivingEvent
{
    protected final class_1293 effectInstance;

    public MobEffectEvent(class_1309 living, class_1293 effectInstance)
    {
        super(living);
        this.effectInstance = effectInstance;
    }

    public class_1293 getEffectInstance()
    {
        return effectInstance;
    }

    @Cancelable
    public static class Remove extends MobEffectEvent
    {
        private final class_1291 effect;

        public Remove(class_1309 living, class_1291 effect)
        {
            super(living, living.method_6112(effect));
            this.effect = effect;
        }

        public Remove(class_1309 living, class_1293 effectInstance)
        {
            super(living, effectInstance);
            this.effect = effectInstance.method_5579();
        }

        public class_1291 getEffect()
        {
            return this.effect;
        }

        @Override
        public class_1293 getEffectInstance()
        {
            return super.getEffectInstance();
        }
    }

    @HasResult
    public static class Applicable extends MobEffectEvent
    {
        public Applicable(class_1309 living, class_1293 effectInstance)
        {
            super(living, effectInstance);
        }

        @Override
        public class_1293 getEffectInstance()
        {
            return super.getEffectInstance();
        }
    }

    public static class Added extends MobEffectEvent
    {
        private final class_1293 oldEffectInstance;
        private final class_1297 source;

        public Added(class_1309 living, class_1293 oldEffectInstance, class_1293 newEffectInstance, class_1297 source)
        {
            super(living, newEffectInstance);
            this.oldEffectInstance = oldEffectInstance;
            this.source = source;
        }

        @Override
        public class_1293 getEffectInstance()
        {
            return super.getEffectInstance();
        }

        public class_1293 getOldEffectInstance()
        {
            return oldEffectInstance;
        }

        public class_1297 getEffectSource()
        {
            return source;
        }
    }

    public static class Expired extends MobEffectEvent
    {
        public Expired(class_1309 living, class_1293 effectInstance)
        {
            super(living, effectInstance);
        }
    }
}
