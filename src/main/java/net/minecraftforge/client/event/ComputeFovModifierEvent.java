package net.minecraftforge.client.event;

import net.minecraft.class_1657;
import net.minecraft.class_310;
import net.minecraft.class_3532;
import net.minecraftforge.eventbus.api.Event;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.ComputeFovModifierEvent}
 *
 * <p>玩家的 FOV 修正算完之后，让模组再调一次。不可取消、无结果，直接改
 * {@code newFovModifier}。{@code Player} = {@code class_1657}。
 *
 * <p><b>初始值照抄上游的算式</b>：{@code newFovModifier = Mth.lerp(<设置项里的 FOV 效果强度>, 1.0, fovModifier)}
 * （{@code class_3532.method_16436(double,double,double)} 就是上游的 {@code Mth.m_14139_}；设置项取自
 * {@code Minecraft.getInstance().options.fovEffectScale()}）。上游把这档设置当 lerp 的起点用，
 * 这里不改算法——改了就是让模组读到一个与我们宣称版本不同的起点。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28）：
 * {@code ComputeFovModifierEvent}（{@code getPlayer()}/{@code getFovModifier()}/{@code getNewFovModifier()}/
 * {@code setNewFovModifier(float)}）。
 *
 * <p><b>未实现</b>：派发本身（派发点在宿主的 FOV 计算路径上）。上游 47.4.28 没有别的成员。
 */
public class ComputeFovModifierEvent extends Event {

    private final class_1657 player;

    private final float fovModifier;

    private float newFovModifier;

    public ComputeFovModifierEvent(class_1657 player, float fovModifier) {
        this.player = player;
        this.fovModifier = fovModifier;
        this.setNewFovModifier((float) class_3532.method_16436(
                ((Number) class_310.method_1551().field_1690.method_41808().method_41753()).doubleValue(),
                1.0D, (double) fovModifier));
    }

    /** 受影响的玩家。 */
    public class_1657 getPlayer() {
        return player;
    }

    /** 玩家的原始 FOV 修正（任何修改与插值之前）。 */
    public float getFovModifier() {
        return fovModifier;
    }

    /** 当前生效的 FOV 修正。 */
    public float getNewFovModifier() {
        return newFovModifier;
    }

    public void setNewFovModifier(float newFovModifier) {
        this.newFovModifier = newFovModifier;
    }
}
