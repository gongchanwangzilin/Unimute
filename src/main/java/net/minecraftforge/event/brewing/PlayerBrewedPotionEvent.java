package net.minecraftforge.event.brewing;

import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraft.class_1657;
import net.minecraft.class_1799;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerBrewedPotionEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class PlayerBrewedPotionEvent extends PlayerEvent
{
    private final class_1799 stack;

    public PlayerBrewedPotionEvent(class_1657 player, class_1799 stack)
    {
        super(player);
        this.stack = stack;
    }

    public class_1799 getStack()
    {
        return stack;
    }
}
