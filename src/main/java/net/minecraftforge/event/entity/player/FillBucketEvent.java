package net.minecraftforge.event.entity.player;

import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;
import net.minecraft.class_239;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 FillBucketEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
@Event.HasResult
public class FillBucketEvent extends PlayerEvent
{

    private final class_1799 current;
    private final class_1937 level;
    private final class_239 target;

    private class_1799 result;

    public FillBucketEvent(class_1657 player, class_1799 current, class_1937 level, class_239 target)
    {
        super(player);
        this.current = current;
        this.level = level;
        this.target = target;
    }

    public class_1799 getEmptyBucket() { return this.current; }
    public class_1937 getLevel(){ return this.level; }
    public class_239 getTarget() { return this.target; }
    public class_1799 getFilledBucket() { return this.result; }
    public void setFilledBucket(class_1799 bucket) { this.result = bucket; }
}
