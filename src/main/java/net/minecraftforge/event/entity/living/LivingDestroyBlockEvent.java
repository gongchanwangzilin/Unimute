package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1309;
import net.minecraft.class_2338;
import net.minecraft.class_2680;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingDestroyBlockEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class LivingDestroyBlockEvent extends LivingEvent
{
    private final class_2338 pos;
    private final class_2680 state;

    public LivingDestroyBlockEvent(class_1309 entity, class_2338 pos, class_2680 state)
    {
        super(entity);
        this.pos = pos;
        this.state = state;
    }

    public class_2680 getState()
    {
        return state;
    }

    public class_2338 getPos()
    {
        return pos;
    }
}
