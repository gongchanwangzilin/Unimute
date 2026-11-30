package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1309;
import net.minecraft.class_1799;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingEntityUseItemEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class LivingEntityUseItemEvent extends LivingEvent
{
    private final class_1799 item;
    private int duration;

    private LivingEntityUseItemEvent(class_1309 entity, class_1799 item, int duration)
    {
        super(entity);
        this.item = item;
        this.setDuration(duration);
    }

    public class_1799 getItem()
    {
        return item;
    }

    public int getDuration()
    {
        return duration;
    }

    public void setDuration(int duration)
    {
        this.duration = duration;
    }

    @Cancelable
    public static class Start extends LivingEntityUseItemEvent
    {
        public Start(class_1309 entity, class_1799 item, int duration)
        {
            super(entity, item, duration);
        }
    }

    @Cancelable
    public static class Tick extends LivingEntityUseItemEvent
    {
        public Tick(class_1309 entity, class_1799 item, int duration)
        {
            super(entity, item, duration);
        }
    }

    @Cancelable
    public static class Stop extends LivingEntityUseItemEvent
    {
        public Stop(class_1309 entity, class_1799 item, int duration)
        {
            super(entity, item, duration);
        }
    }

    public static class Finish extends LivingEntityUseItemEvent
    {
        private class_1799 result;
        public Finish(class_1309 entity, class_1799 item, int duration, class_1799 result)
        {
            super(entity, item, duration);
            this.setResultStack(result);
        }

        public class_1799 getResultStack()
        {
            return result;
        }

        public void setResultStack(class_1799 result)
        {
            this.result = result;
        }
    }
}
