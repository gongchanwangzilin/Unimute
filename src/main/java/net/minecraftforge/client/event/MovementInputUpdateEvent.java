package net.minecraftforge.client.event;

import net.minecraft.class_1657;
import net.minecraft.class_744;
import net.minecraftforge.event.entity.player.PlayerEvent;

/**
 * upstream: Forge 47.4.28 {@code net.minecraftforge.client.event.MovementInputUpdateEvent}
 *
 * <p>玩家的移动输入更新完之后派发（模组在这里改前冲量、跳跃、潜行等，做键位/飞行/自定义移动）。
 * MC 类型按运行期 intermediary 名：{@code Input} = {@code class_744}（{@code net.minecraft.client.player.Input}，
 * intermediary jar 里它是普通类，{@code field_3907} 等为 public float）、{@code Player} = {@code class_1657}。
 *
 * <p><b>注解与继承照抄上游</b>：父类是 {@code net.minecraftforge.event.entity.player.PlayerEvent}
 * （所以按 {@code PlayerEvent}/{@code LivingEvent}/{@code EntityEvent} 登记的监听器都能收到它），
 * 类上<b>既没有</b> {@code @Cancelable} <b>也没有</b> {@code @HasResult}——上游连
 * {@code Cancelable} 的 import 都没有。给这里标 {@code @Cancelable} 会让模组的
 * {@code setCanceled(true)} 从上游的 {@code UnsupportedOperationException} 变成静默成功。
 *
 * <p><b>已实现</b>（成员名、描述符、构造器可见性逐条对齐上游 47.4.28 {@code javap}）：
 * 构造器 {@code (Player, Input)}（上游标 {@code @ApiStatus.Internal}，它照常 {@code super(player)}，
 * 本仓可见性按上游的 {@code public} 保留）、{@code getInput()}、以及继承来的 {@code getEntity()}。
 *
 * <p><b>未实现</b>：派发本身（上游挂在 {@code LocalPlayer#aiStep} 更新完输入之后）。
 * 派发接上之前模组的监听器不会被调用——那是「我们还没做」，这里不伪造一个 {@code Input} 实例。
 */
public class MovementInputUpdateEvent extends PlayerEvent {

    private final class_744 input;

    public MovementInputUpdateEvent(class_1657 player, class_744 input) {
        super(player);
        this.input = input;
    }

    /** 玩家的移动输入。 */
    public class_744 getInput() {
        return input;
    }
}
