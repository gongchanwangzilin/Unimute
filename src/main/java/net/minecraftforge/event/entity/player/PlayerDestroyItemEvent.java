package net.minecraftforge.event.entity.player;

import net.minecraft.class_1268;
import net.minecraft.class_1657;
import net.minecraft.class_1799;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayerDestroyItemEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class PlayerDestroyItemEvent extends PlayerEvent
{
    private final class_1799 original;
    private final class_1268 hand;
    public PlayerDestroyItemEvent(class_1657 player, class_1799 original, class_1268 hand)
    {
        super(player);
        this.original = original;
        this.hand = hand;
    }

    public class_1799 getOriginal() { return this.original; }
    public class_1268 getHand() { return this.hand; }

}
