package net.minecraftforge.event.entity.player;

import net.minecraft.class_1268;
import net.minecraft.class_1271;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ArrowNockEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class ArrowNockEvent extends PlayerEvent
{
    private final class_1799 bow;
    private final class_1268 hand;
    private final class_1937 level;
    private final boolean hasAmmo;
    private class_1271<class_1799> action;

    public ArrowNockEvent(class_1657 player, class_1799 item, class_1268 hand, class_1937 level, boolean hasAmmo)
    {
        super(player);
        this.bow = item;
        this.hand = hand;
        this.level = level;
        this.hasAmmo = hasAmmo;
    }

    public class_1799 getBow() { return this.bow; }
    public class_1937 getLevel() { return this.level; }
    public class_1268 getHand() { return this.hand; }
    public boolean hasAmmo() { return this.hasAmmo; }
    public class_1271<class_1799> getAction()
    {
        return this.action;
    }

    public void setAction(class_1271<class_1799> action)
    {
        this.action = action;
    }
}
