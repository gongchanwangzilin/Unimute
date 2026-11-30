package net.minecraftforge.event.level;

import net.minecraftforge.eventbus.api.Event.HasResult;
import net.minecraft.class_1936;
import net.minecraft.class_2338;
import net.minecraft.class_2975;
import net.minecraft.class_5321;
import net.minecraft.class_5819;
import net.minecraft.class_6880;
import net.minecraft.class_7924;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 SaplingGrowTreeEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@HasResult
public class SaplingGrowTreeEvent extends LevelEvent
{
    private final class_5819 randomSource;
    private final class_2338 pos;
    private class_6880<class_2975<?, ?>> feature;

    public SaplingGrowTreeEvent(class_1936 level, class_5819 randomSource, class_2338 pos, class_6880<class_2975<?, ?>> feature)
    {
        super(level);
        this.randomSource = randomSource;
        this.pos = pos;
        this.feature = feature;
    }

    public class_5819 getRandomSource()
    {
        return this.randomSource;
    }

    public class_2338 getPos()
    {
        return pos;
    }

    public class_6880<class_2975<?, ?>> getFeature()
    {
        return feature;
    }

    public void setFeature(class_6880<class_2975<?, ?>> feature)
    {
        this.feature = feature;
    }

    public void setFeature(class_5321<class_2975<?, ?>> featureKey)
    {
        this.feature = this.getLevel().method_30349().method_30530(class_7924.field_41239).method_40264(featureKey).orElse(null);
    }
}
