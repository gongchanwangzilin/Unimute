package net.minecraftforge.event.village;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import java.util.List;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_3852;
import net.minecraft.class_3853;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 VillagerTradesEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class VillagerTradesEvent extends Event
{

    protected Int2ObjectMap<List<class_3853.class_1652>> trades;
    protected class_3852 type;

    public VillagerTradesEvent(Int2ObjectMap<List<class_3853.class_1652>> trades, class_3852 type)
    {
        this.trades = trades;
        this.type = type;
    }

    public Int2ObjectMap<List<class_3853.class_1652>> getTrades()
    {
        return trades;
    }

    public class_3852 getType()
    {
        return type;
    }

}
