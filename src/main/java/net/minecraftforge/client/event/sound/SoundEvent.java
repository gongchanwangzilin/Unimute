package net.minecraftforge.client.event.sound;

import net.minecraft.class_1113;
import net.minecraft.class_1140;
import net.minecraft.class_4224;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.sound.SoundEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：基类抽象、构造器 {@code protected}，
 * 嵌套子类 {@code SoundSourceEvent} 是 {@code abstract static}（模组写
 * {@code addListener(SoundEvent.SoundSourceEvent.class, …)} 时用的是这个**嵌套层级**，
 * 把它提成顶层类会让那条登记永远匹配不上）。MC 类型写 intermediary 名（{@code class_1140} =
 * {@code SoundEngine}、{@code class_1113} = {@code SoundInstance}、{@code class_4224} =
 * {@code com.mojang.blaze3d.audio.Channel}）。
 *
 * <p><b>已实现</b>：{@code SoundEvent(SoundEngine)} / {@code getEngine()}；
 * {@code SoundSourceEvent(SoundEngine, SoundInstance, Channel)} 与
 * {@code getSound()} / {@code getChannel()} / {@code getName()}。
 * {@code getName()} 取的是上游那两跳：{@code sound.getLocation().getPath()}
 * （intermediary {@code method_4775().method_12832()}，对着 {@code libs/minecraft-1.20.1-intermediary.jar}
 * 的 {@code class_1113} / {@code class_2960} 成员表核对过）。
 * <b>未实现</b>：无成员缺项。
 *
 * <p>本类不在本轮交付清单里，但 {@code PlaySoundEvent} 与 {@code PlaySoundSourceEvent} 的上游父类就是它：
 * 少了它那两件无法编译，而且 {@code getEngine()}/{@code getName()} 这两个模组真会调的成员会直接缺位。
 */
public abstract class SoundEvent extends Event {

    private final class_1140 engine;

    protected SoundEvent(class_1140 engine) {
        this.engine = engine;
    }

    public class_1140 getEngine() {
        return engine;
    }

    /** 声音已经在音频通道上开始播放。 */
    public static abstract class SoundSourceEvent extends SoundEvent {

        private final class_1113 sound;

        private final class_4224 channel;

        private final String name;

        protected SoundSourceEvent(class_1140 engine, class_1113 sound, class_4224 channel) {
            super(engine);
            this.sound = sound;
            this.channel = channel;
            this.name = sound.method_4775().method_12832();
        }

        public class_1113 getSound() {
            return sound;
        }

        public class_4224 getChannel() {
            return channel;
        }

        /** 声音位置（资源路径），与上游一样是 {@code ResourceLocation#getPath()}。 */
        public String getName() {
            return name;
        }
    }
}
