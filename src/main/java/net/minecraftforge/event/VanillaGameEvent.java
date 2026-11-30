package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1297;
import net.minecraft.class_1937;
import net.minecraft.class_243;
import net.minecraft.class_5712;
import net.minecraft.class_5712;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 VanillaGameEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class VanillaGameEvent extends Event
{
    private final class_1937 level;
    private final class_5712 vanillaEvent;
    private final class_243 position;
    private final class_5712.class_7397 context;

    public VanillaGameEvent(class_1937 level, class_5712 vanillaEvent, class_243 position, class_5712.class_7397 context)
    {
        this.level = level;
        this.vanillaEvent = vanillaEvent;
        this.position = position;
        this.context = context;
    }

    public class_1937 getLevel()
    {
        return level;
    }

    public class_1297 getCause()
    {
        return context.comp_713();
    }

    public class_5712 getVanillaEvent()
    {
        return vanillaEvent;
    }

    public class_243 getEventPosition()
    {
        return position;
    }

    public class_5712.class_7397 getContext()
    {
        return context;
    }
}
