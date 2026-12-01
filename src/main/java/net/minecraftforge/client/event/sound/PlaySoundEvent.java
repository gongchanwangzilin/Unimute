package net.minecraftforge.client.event.sound;

import net.minecraft.class_1113;
import net.minecraft.class_1140;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.sound.PlaySoundEvent}
 *
 * <p>机械移植自 {@code forge-1.20.1-47.4.28-sources.jar}：父类是 {@code SoundEvent}（不是顶层
 * {@code net.minecraftforge.client.event.Event}——模组按 {@code SoundEvent} 登记监听时靠的就是这一层）。
 * 成员：构造器 {@code (SoundEngine, SoundInstance)}、{@code getName()}、{@code getOriginalSound()}、
 * {@code getSound()}、{@code setSound(SoundInstance)}。MC 类型写 intermediary 名（{@code class_1140} =
 * {@code SoundEngine}、{@code class_1113} = {@code SoundInstance}）。
 *
 * <p><b>已实现</b>：全部四个成员。{@code setSound(null)} 是上游明确支持的语义——传 {@code null} 表示
 * 「这条声音不放了」，所以 {@code getSound()} 可能返回 {@code null}，这是**约定本身**，不是我们偷偷降级：
 * 这里既不加非空守卫，也不把 {@code null} 换成别的值。{@code getName()} 与上游同源，取
 * {@code originalSound.getLocation().getPath()}（intermediary {@code method_4775().method_12832()}）。
 * <b>未实现</b>：无成员缺项。
 *
 * <p>它自己的 {@code name} 取的是**原始**声音的位置（上游字段 {@code originalSound} 与 {@code name}
 * 都在构造时定死），所以模组用 {@code setSound} 换掉声音之后，{@code getName()} 仍然是原声名——
 * 照抄这一点很重要：按「换成新声音名」实现会让按名字分支的模组读到不存在的名字。
 */
public class PlaySoundEvent extends SoundEvent {

    private final String name;

    private final class_1113 originalSound;

    private class_1113 sound;

    public PlaySoundEvent(class_1140 manager, class_1113 sound) {
        super(manager);
        this.originalSound = sound;
        this.name = sound.method_4775().method_12832();
        this.setSound(sound);
    }

    public String getName() {
        return name;
    }

    public class_1113 getOriginalSound() {
        return originalSound;
    }

    public class_1113 getSound() {
        return sound;
    }

    public void setSound(class_1113 newSound) {
        this.sound = newSound;
    }
}
