package net.minecraftforge.event.entity.player;

import net.minecraft.class_1657;
import net.minecraft.class_1914;
import net.minecraft.class_3988;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 TradeWithVillagerEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class TradeWithVillagerEvent extends PlayerEvent
{
    private final class_1914 offer;
    private final class_3988 abstractVillager;

    public TradeWithVillagerEvent(class_1657 player, class_1914 offer, class_3988 abstractVillager)
    {
        super(player);
        this.offer = offer;
        this.abstractVillager = abstractVillager;
    }

    public class_1914 getMerchantOffer()
    {
        return offer;
    }

    public class_3988 getAbstractVillager()
    {
        return abstractVillager;
    }
}
