package net.minecraftforge.event.brewing;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1799;
import net.minecraft.class_2371;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PotionBrewEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class PotionBrewEvent extends Event
{
    private class_2371<class_1799> stacks;

    protected PotionBrewEvent(class_2371<class_1799> stacks)
    {
        this.stacks = stacks;
    }

    public class_1799 getItem(int index)
    {
        if (index < 0 || index >= stacks.size()) return class_1799.field_8037;
        return stacks.get(index);
    }

    public void setItem(int index, class_1799 stack)
    {
        if (index < stacks.size())
        {
            stacks.set(index, stack);
        }
    }

    public int getLength()
    {
        return stacks.size();
    }

    @Cancelable
    public static class Pre extends PotionBrewEvent
    {
        public Pre(class_2371<class_1799> stacks)
        {
            super(stacks);
        }
    }

    public static class Post extends PotionBrewEvent
    {
        public Post(class_2371<class_1799> stacks)
        {
            super(stacks);
        }
    }
}
