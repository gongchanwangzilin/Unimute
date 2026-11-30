package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1303;
import net.minecraft.class_1657;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerXpEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class PlayerXpEvent extends PlayerEvent
{

    public PlayerXpEvent(class_1657 player)
    {
        super(player);
    }

    @Cancelable
    public static class PickupXp extends PlayerXpEvent
    {

        private final class_1303 orb;

        public PickupXp(class_1657 player, class_1303 orb)
        {
            super(player);
            this.orb = orb;
        }

        public class_1303 getOrb()
        {
            return orb;
        }

    }

    @Cancelable
    public static class XpChange extends PlayerXpEvent
    {

        private int amount;

        public XpChange(class_1657 player, int amount)
        {
            super(player);
            this.amount = amount;
        }

        public int getAmount()
        {
            return this.amount;
        }

        public void setAmount(int amount)
        {
            this.amount = amount;
        }

    }

    @Cancelable
    public static class LevelChange extends PlayerXpEvent
    {

        private int levels;

        public LevelChange(class_1657 player, int levels)
        {
            super(player);
            this.levels = levels;
        }

        public int getLevels()
        {
            return this.levels;
        }

        public void setLevels(int levels)
        {
            this.levels = levels;
        }

    }

}
