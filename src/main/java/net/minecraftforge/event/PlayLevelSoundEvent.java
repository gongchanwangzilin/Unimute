package net.minecraftforge.event;

import java.util.Objects;
import net.minecraftforge.eventbus.api.Cancelable;
import net.minecraftforge.eventbus.api.Event;
import net.minecraft.class_1111;
import net.minecraft.class_1297;
import net.minecraft.class_1937;
import net.minecraft.class_243;
import net.minecraft.class_3414;
import net.minecraft.class_3419;
import net.minecraft.class_6880;

/**
 * 机械移植自 forge-1.20.1-47.4.28-sources.jar 的 PlayLevelSoundEvent.java：
 * 去掉注释、类名换成 intermediary（对着 libs/minecraft-1.20.1-intermediary.jar 编），成员签名与方法体保持上游语义未改。
 */
@Cancelable
public class PlayLevelSoundEvent extends Event
{
    private final class_1937 level;
    private final float originalVolume;
    private final float originalPitch;
    private class_6880<class_3414> sound;
    private class_3419 source;
    private float newVolume;
    private float newPitch;

    public PlayLevelSoundEvent(class_1937 level, class_6880<class_3414> sound, class_3419 source, float volume, float pitch)
    {
        this.level = level;
        this.sound = sound;
        this.source = source;
        this.originalVolume = volume;
        this.originalPitch = pitch;
        this.newVolume = volume;
        this.newPitch = pitch;
    }

    public class_1937 getLevel()
    {
        return this.level;
    }

    public class_6880<class_3414> getSound()
    {
        return this.sound;
    }

    public void setSound(class_6880<class_3414> sound)
    {
        this.sound = sound;
    }

    public class_3419 getSource()
    {
        return this.source;
    }

    public void setSource(class_3419 source)
    {
        Objects.requireNonNull(source, "class_1111 source cannot be null");
        this.source = source;
    }

    public float getOriginalVolume()
    {
        return this.originalVolume;
    }

    public float getOriginalPitch()
    {
        return this.originalPitch;
    }

    public float getNewVolume()
    {
        return this.newVolume;
    }

    public void setNewVolume(float newVolume)
    {
        this.newVolume = newVolume;
    }

    public float getNewPitch()
    {
        return this.newPitch;
    }

    public void setNewPitch(float newPitch)
    {
        this.newPitch = newPitch;
    }

    public static class AtEntity extends PlayLevelSoundEvent
    {
        private final class_1297 entity;

        public AtEntity(class_1297 entity, class_6880<class_3414> sound, class_3419 source, float volume, float pitch)
        {
            super(entity.method_37908(), sound, source, volume, pitch);
            this.entity = entity;
        }

        public class_1297 getEntity()
        {
            return this.entity;
        }
    }

    public static class AtPosition extends PlayLevelSoundEvent
    {
        private final class_243 position;

        public AtPosition(class_1937 level, class_243 position, class_6880<class_3414> sound, class_3419 source, float volume, float pitch)
        {
            super(level, sound, source, volume, pitch);
            this.position = position;
        }

        public class_243 getPosition()
        {
            return this.position;
        }
    }
}
