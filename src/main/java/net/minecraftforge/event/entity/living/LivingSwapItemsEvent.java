package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1309;
import net.minecraft.class_1799;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingSwapItemsEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class LivingSwapItemsEvent extends LivingEvent
{

    public LivingSwapItemsEvent(class_1309 entity)
    {
        super(entity);
    }

    @Cancelable
    public static class Hands extends LivingSwapItemsEvent
    {
        private class_1799 toMainHand;
        private class_1799 toOffHand;

        public Hands(class_1309 entity)
        {
            super(entity);
            this.toMainHand = entity.method_6079();
            this.toOffHand = entity.method_6047();
        }

        public class_1799 getItemSwappedToMainHand()
        {
            return toMainHand;
        }

        public class_1799 getItemSwappedToOffHand()
        {
            return toOffHand;
        }

        public void setItemSwappedToMainHand(class_1799 item)
        {
            this.toMainHand = item;
        }

        public void setItemSwappedToOffHand(class_1799 item)
        {
            this.toOffHand = item;
        }
    }
}
