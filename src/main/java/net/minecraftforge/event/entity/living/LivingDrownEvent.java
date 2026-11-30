package net.minecraftforge.event.entity.living;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraft.class_1309;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingDrownEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class LivingDrownEvent extends LivingEvent {
    private boolean isDrowning;
    private float damageAmount;
    private int bubbleCount;

    public LivingDrownEvent(class_1309 entity, boolean isDrowning, float damageAmount, int bubbleCount) {
        super(entity);
        this.isDrowning = isDrowning;
        this.damageAmount = damageAmount;
        this.bubbleCount = bubbleCount;
    }

    @Deprecated(forRemoval = true, since = "1.20.1")
    public LivingDrownEvent(class_1309 entity, boolean isDrowning) {
    	this(entity, isDrowning, 2.0F, 8);
    }

    public boolean isDrowning() {
        return isDrowning;
    }

    public void setDrowning(boolean isDrowning) {
        this.isDrowning = isDrowning;
    }

    public float getDamageAmount() {
        return damageAmount;
    }

    public void setDamageAmount(float damageAmount) {
        this.damageAmount = damageAmount;
    }

    public int getBubbleCount() {
        return bubbleCount;
    }

    public void setBubbleCount(int bubbleCount) {
        this.bubbleCount = bubbleCount;
    }

    @Override
    public void setCanceled(boolean cancel) {
        super.setCanceled(cancel);
    }
}
