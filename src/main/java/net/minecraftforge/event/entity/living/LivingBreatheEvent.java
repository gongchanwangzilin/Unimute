package net.minecraftforge.event.entity.living;

import net.minecraft.class_1309;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 LivingBreatheEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class LivingBreatheEvent extends LivingEvent {
    private boolean canBreathe;
    private boolean canRefillAir;
    private int consumeAirAmount;
    private int refillAirAmount;

    @Deprecated(forRemoval = true, since = "1.20.1")
    public LivingBreatheEvent(class_1309 entity, boolean canBreathe, int consumeAirAmount, int refillAirAmount) {
    	this(entity, canBreathe, consumeAirAmount, refillAirAmount, canBreathe);
    }

    public LivingBreatheEvent(class_1309 entity, boolean canBreathe, int consumeAirAmount, int refillAirAmount, boolean canRefillAir) {
        super(entity);
        this.canBreathe = canBreathe;
        this.canRefillAir = canRefillAir;
        this.consumeAirAmount = Math.max(consumeAirAmount, 0);
        this.refillAirAmount = Math.max(refillAirAmount, 0);
    }

    public boolean canBreathe() {
        return canBreathe;
    }

    public void setCanBreathe(boolean canBreathe) {
        this.canBreathe = canBreathe;
    }

    public boolean canRefillAir() {
        return canRefillAir;
    }

    public void setCanRefillAir(boolean canRefillAir) {
        this.canRefillAir = canRefillAir;
    }

    public int getConsumeAirAmount() {
        return consumeAirAmount;
    }

    public void setConsumeAirAmount(int consumeAirAmount) {
        this.consumeAirAmount = Math.max(consumeAirAmount, 0);
    }

    public int getRefillAirAmount() {
        return refillAirAmount;
    }

    public void setRefillAirAmount(int refillAirAmount) {
        this.refillAirAmount = Math.max(refillAirAmount, 0);
    }
}
