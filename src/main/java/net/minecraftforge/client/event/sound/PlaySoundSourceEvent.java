package net.minecraftforge.client.event.sound;

import net.minecraft.class_1113;
import net.minecraft.class_1140;
import net.minecraft.class_4224;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.sound.PlaySoundSourceEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：本类**没有自己的成员**，全部语义在父类
 * {@code SoundEvent.SoundSourceEvent} 上（{@code getSound()} / {@code getChannel()} / {@code getName()} /
 * {@code getEngine()}）。父类必须是嵌套形态——模组会写
 * {@code addListener(SoundEvent.SoundSourceEvent.class, …)} 按父类收全部音源事件。
 *
 * <p>MC 类型写 intermediary 名（{@code class_1140} = {@code SoundEngine}、{@code class_1113} =
 * {@code SoundInstance}、{@code class_4224} = {@code com.mojang.blaze3d.audio.Channel}）。
 *
 * <p><b>已实现</b>：构造器 {@code (SoundEngine, SoundInstance, Channel)}（唯一成员）。
 * <b>未实现</b>：无。
 */
public class PlaySoundSourceEvent extends SoundEvent.SoundSourceEvent {

    public PlaySoundSourceEvent(class_1140 engine, class_1113 sound, class_4224 channel) {
        super(engine, sound, channel);
    }
}
