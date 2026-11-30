package net.minecraftforge.event.level;

import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_2338;
import net.minecraft.class_2680;
import net.minecraft.class_3746;
import net.minecraft.class_5819;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 AlterGroundEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
public class AlterGroundEvent extends Event {
    private final class_3746 level;
    private final class_5819 random;
    private final class_2338 pos;
    private final class_2680 originalAltered;
    private class_2680 newAltered;

    public AlterGroundEvent(class_3746 level, class_5819 random, class_2338 pos, class_2680 altered) {
        super();
        this.level = level;
        this.random = random;
        this.pos = pos;
        this.originalAltered = altered;
        this.newAltered = altered;
    }

    public class_3746 getLevel() {
        return this.level;
    }

    public class_5819 getRandom() {
        return this.random;
    }

    public class_2338 getPos() {
        return this.pos;
    }

    public class_2680 getOriginalAlteredState() {
        return this.originalAltered;
    }

    public class_2680 getNewAlteredState() {
        return this.newAltered;
    }

    public void setNewAlteredState(class_2680 newAltered) {
        this.newAltered = newAltered;
    }
}
