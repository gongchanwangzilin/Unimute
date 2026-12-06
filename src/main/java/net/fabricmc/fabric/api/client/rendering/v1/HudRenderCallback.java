package net.fabricmc.fabric.api.client.rendering.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_332;

/**
 * 上游 {@code fabric-rendering-v1 3.0.8+1802ada577}（Minecraft 1.20.1）的 {@code HudRenderCallback}。
 *
 * <p><b>依据</b>：{@code fabric-rendering-v1-3.0.8+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code interface}、一个静态 {@code Event} 字段 {@code EVENT}、
 * 一个抽象方法 {@code onHudRender(MatrixStack, float)}，静态初始化块用
 * {@code EventFactory.createArrayBacked} 造事件并按数组顺序调用。
 *
 * <h2>对齐情况</h2>
 *
 * <p><b>两个成员全部实现，无未实现成员</b>：
 *
 * <ul>
 *   <li>{@code EVENT}——用 {@link EventFactory#createArrayBacked} 造，聚合语义是上游字节码里那一套
 *       「遍历监听器数组、逐个 {@code onHudRender(matrices, tickDelta)}、不提前结束」。</li>
 *   <li>{@code onHudRender(class_332 matrices, float tickDelta)}——抽象声明，由模组实现。</li>
 * </ul>
 *
 * <h2>派发现状（说清楚）</h2>
 *
 * <p>宿主没有 GUI（{@code ClientHooks#headless()} 恒为真，没有窗口、没有 HUD 绘制循环），
 * 所以 {@code EVENT} 的 {@code invoker()} 目前不会被任何产品代码调用：模组注册的回调不会执行。
 * 这与同族的 {@code ClientTickEvents} 不同——tick 有宿主自己的派发点，HUD 绘制没有。
 * 这一条属于「本次加载我们放弃了什么」那一栏，不伪装成「注册成功就会画」。
 */
public interface HudRenderCallback {

    /** HUD 绘制事件：每个 HUD 帧按注册顺序调用全部监听器。 */
    Event<HudRenderCallback> EVENT = EventFactory.createArrayBacked(HudRenderCallback.class,
            listeners -> (matrices, tickDelta) -> {
                for (HudRenderCallback listener : listeners) {
                    listener.onHudRender(matrices, tickDelta);
                }
            });

    /**
     * 画一帧 HUD。
     *
     * @param matrices  当前的矩阵栈
     * @param tickDelta 本帧的时间插值（0..1）
     */
    void onHudRender(class_332 matrices, float tickDelta);
}
