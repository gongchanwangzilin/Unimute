package net.fabricmc.fabric.api.client.rendering.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_332;

/**
 * 上游 {@code fabric-rendering-v1 0.92.2}（Minecraft 1.20.1）的 {@code HudRenderCallback}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>公开面逐字取自 {@code javap -p -s}：一个 {@code public static final Event<HudRenderCallback>} 字段
 * {@code EVENT} 与一个抽象方法 {@code onHudRender(class_332, float)}（{@code class_332} 是原版的
 * {@code DrawContext}/矩阵栈，{@code float} 是 tick 内的插值进度）。
 *
 * <h2>数组语义</h2>
 *
 * <p>void 回调：每一帧按注册顺序调用全部监听器，不提前终止、不吞异常。渲染帧里抛异常会打断整帧绘制，
 * 所以这里不 catch——让它在游戏日志里带完整栈出现，比变成「画面偶尔缺一块」好查得多。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有在 HUD 绘制后调 {@code EVENT.invoker()}：订阅会被收下，回调一次都不会发生，
 * 启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。这条是我方债，不是模组写错。
 */
public interface HudRenderCallback {

    /** 每个 HUD 帧的回调集合。 */
    Event<HudRenderCallback> EVENT = EventFactory.createArrayBacked(HudRenderCallback.class,
            listeners -> (drawContext, tickDelta) -> {
                for (HudRenderCallback listener : listeners) {
                    listener.onHudRender(drawContext, tickDelta);
                }
            });

    /**
     * 在 HUD 上绘制。
     *
     * @param drawContext 本帧的绘制上下文
     * @param tickDelta 距上一个 tick 的插值进度，{@code [0,1)}
     */
    void onHudRender(class_332 drawContext, float tickDelta);
}
