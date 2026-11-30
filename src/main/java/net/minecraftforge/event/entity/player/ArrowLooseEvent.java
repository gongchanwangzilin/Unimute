package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ArrowLooseEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class ArrowLooseEvent extends PlayerEvent
{
    private final class_1799 bow;
    private final class_1937 level;
    private final boolean hasAmmo;
    private int charge;

    public ArrowLooseEvent(class_1657 player, class_1799 bow, class_1937 level, int charge, boolean hasAmmo)
    {
        super(player);
        this.bow = bow;
        this.level = level;
        this.charge = charge;
        this.hasAmmo = hasAmmo;
    }

    public class_1799 getBow() { return this.bow; }
    public class_1937 getLevel() { return this.level; }
    public boolean hasAmmo() { return this.hasAmmo; }
    public int getCharge() { return this.charge; }
    public void setCharge(int charge) { this.charge = charge; }
}
