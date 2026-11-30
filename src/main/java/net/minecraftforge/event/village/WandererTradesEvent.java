package net.minecraftforge.event.village;

import java.util.List;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_3853;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 WandererTradesEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class WandererTradesEvent extends Event
{

    protected List<class_3853.class_1652> generic;
    protected List<class_3853.class_1652> rare;

    public WandererTradesEvent(List<class_3853.class_1652> generic, List<class_3853.class_1652> rare)
    {
        this.generic = generic;
        this.rare = rare;
    }

    public List<class_3853.class_1652> getGenericTrades()
    {
        return generic;
    }

    public List<class_3853.class_1652> getRareTrades()
    {
        return rare;
    }
}
