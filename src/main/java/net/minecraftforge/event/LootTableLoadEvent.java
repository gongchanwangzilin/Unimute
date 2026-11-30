package net.minecraftforge.event;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_2960;
import net.minecraft.class_52;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LootTableLoadEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class LootTableLoadEvent extends Event
{
    private final class_2960 name;
    private class_52 table;

    public LootTableLoadEvent(class_2960 name, class_52 table)
    {
        this.name = name;
        this.table = table;
    }

    public class_2960 getName()
    {
        return this.name;
    }

    public class_52 getTable()
    {
        return this.table;
    }

    public void setTable(class_52 table)
    {
        this.table = table;
    }
}
