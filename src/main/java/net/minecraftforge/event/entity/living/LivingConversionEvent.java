package net.minecraftforge.event.entity.living;

import java.util.function.Consumer;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1299;
import net.minecraft.class_1309;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingConversionEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class LivingConversionEvent extends LivingEvent
{
    public LivingConversionEvent(class_1309 entity)
    {
        super(entity);
    }

    @Cancelable
    public static class Pre extends LivingConversionEvent
    {
        private final class_1299<? extends class_1309> outcome;
        private final Consumer<Integer> timer;

        public Pre(class_1309 entity, class_1299<? extends class_1309> outcome, Consumer<Integer> timer)
        {
            super(entity);
            this.outcome = outcome;
            this.timer = timer;
        }

        public class_1299<? extends class_1309> getOutcome()
        {
            return outcome;
        }

        public void setConversionTimer(int ticks)
        {
            timer.accept(ticks);
        }
    }

    public static class Post extends LivingConversionEvent
    {
        private final class_1309 outcome;

        public Post(class_1309 entity, class_1309 outcome)
        {
            super(entity);
            this.outcome = outcome;
        }

        public class_1309 getOutcome()
        {
            return outcome;
        }
    }
}
