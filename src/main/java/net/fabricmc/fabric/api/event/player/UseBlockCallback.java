package net.fabricmc.fabric.api.event.player;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_1268;
import net.minecraft.class_1269;
import net.minecraft.class_1657;
import net.minecraft.class_1937;
import net.minecraft.class_3965;

/**
 * 上游 {@code fabric-api 0.92.12}（Minecraft 1.20.1）的 {@code UseBlockCallback}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面只有两项：{@code EVENT} 与 {@code interact(player, world, hand, hitResult)}，两项都已实现，
 * 没有未实现的成员。方法签名逐字对齐 {@code javap} 自 {@code fabric-events-interaction-v0-0.92.12.jar}
 * 输出（形参是 intermediary 名：{@code class_1657} 玩家、{@code class_1937} 世界、{@code class_1268} 手、
 * {@code class_3965} 方块命中结果、{@code class_1269} 动作结果）。
 *
 * <h2>数组语义</h2>
 *
 * <p>上游语义是「按注册顺序调用全部监听器，第一个返回非 {@code PASS} 的结果即终止并采用它」；一个监听器
 * 都没有时返回 {@code PASS}。这里照此实现——<b>不是</b>「只调第一个监听器」，也不是「全部调完取最后一个」。
 *
 * <h2>派发点</h2>
 *
 * <p>本类只提供事件对象与订阅入口，宿主目前<b>还没有</b>真实派发点：订阅会被记下来，回调一次都不会发生。
 * 这件事在启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 明说，不做事后解释。
 */
public interface UseBlockCallback {

    Event<UseBlockCallback> EVENT = EventFactory.createArrayBacked(UseBlockCallback.class,
            listeners -> (player, world, hand, hitResult) -> {
                for (UseBlockCallback listener : listeners) {
                    class_1269 result = listener.interact(player, world, hand, hitResult);
                    if (result != class_1269.field_5811) {
                        return result;
                    }
                }
                return class_1269.field_5811;
            });

    /**
     * @param player    使用方块的玩家
     * @param world     发生的世界
     * @param hand      出手的那只手
     * @param hitResult 命中的方块与面
     * @return {@code PASS} 表示不接管，交回原版或下一个监听器
     */
    class_1269 interact(class_1657 player, class_1937 world, class_1268 hand, class_3965 hitResult);
}
