package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Event.HasResult;
import net.minecraft.class_1297;
import net.minecraft.class_1657;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 CriticalHitEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@HasResult
public class CriticalHitEvent extends PlayerEvent
{
    private float damageModifier;
    private final float oldDamageModifier;
    private final class_1297 target;
    private final boolean vanillaCritical;

    public CriticalHitEvent(class_1657 player, class_1297 target, float damageModifier, boolean vanillaCritical)
    {
        super(player);
        this.target = target;
        this.damageModifier = damageModifier;
        this.oldDamageModifier = damageModifier;
        this.vanillaCritical = vanillaCritical;
    }

    public class_1297 getTarget()
    {
        return target;
    }

    public void setDamageModifier(float mod)
    {
        this.damageModifier = mod;
    }

    public float getDamageModifier()
    {
        return this.damageModifier;
    }

    public float getOldDamageModifier()
    {
        return this.oldDamageModifier;
    }

    public boolean isVanillaCritical()
    {
        return vanillaCritical;
    }
}
