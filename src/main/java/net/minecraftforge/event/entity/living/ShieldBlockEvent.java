package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1282;
import net.minecraft.class_1309;
import net.minecraft.class_3532;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 ShieldBlockEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class ShieldBlockEvent extends LivingEvent
{
    private final class_1282 source;
    private final float originalBlocked;
    private float dmgBlocked;
    private boolean shieldTakesDamage = true;

    public ShieldBlockEvent(class_1309 blocker, class_1282 source, float blocked)
    {
        super(blocker);
        this.source = source;
        this.originalBlocked = blocked;
        this.dmgBlocked = blocked;
    }

    public class_1282 getDamageSource()
    {
        return this.source;
    }

    public float getOriginalBlockedDamage()
    {
        return this.originalBlocked;
    }

    public float getBlockedDamage()
    {
        return this.dmgBlocked;
    }

    public boolean shieldTakesDamage()
    {
        return this.shieldTakesDamage;
    }

    public void setBlockedDamage(float blocked)
    {
        this.dmgBlocked = class_3532.method_15363(blocked, 0, this.originalBlocked);
    }

    public void setShieldTakesDamage(boolean damage)
    {
        this.shieldTakesDamage = damage;
    }

}
