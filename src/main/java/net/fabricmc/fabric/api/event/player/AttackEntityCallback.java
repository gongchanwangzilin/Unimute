package net.fabricmc.fabric.api.event.player;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_1268;
import net.minecraft.class_1269;
import net.minecraft.class_1297;
import net.minecraft.class_1657;
import net.minecraft.class_1937;
import net.minecraft.class_3966;

/**
 * 上游 {@code fabric-api 0.92.12}（Minecraft 1.20.1）的 {@code AttackEntityCallback}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面两项：{@code EVENT} 与 {@code interact(player, world, hand, entity, hitResult)}，两项都已实现。
 * 签名逐字取自 {@code fabric-events-interaction-v0-0.92.12.jar} 的 {@code javap} 输出。语义与
 * {@link UseEntityCallback} 对称：同一组形参，返回 {@code PASS} 时不接管。
 *
 * <h2>数组语义</h2>
 *
 * <p>按注册顺序调用全部监听器，第一个返回非 {@code PASS} 的结果终止并采用；无监听器时返回 {@code PASS}。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public interface AttackEntityCallback {

    Event<AttackEntityCallback> EVENT = EventFactory.createArrayBacked(AttackEntityCallback.class,
            listeners -> (player, world, hand, entity, hitResult) -> {
                for (AttackEntityCallback listener : listeners) {
                    class_1269 result = listener.interact(player, world, hand, entity, hitResult);
                    if (result != class_1269.field_5811) {
                        return result;
                    }
                }
                return class_1269.field_5811;
            });

    /**
     * @param player    出手的玩家
     * @param world     发生的世界
     * @param hand      出手的那只手
     * @param entity    被左键的实体
     * @param hitResult 命中位置
     * @return {@code PASS} 表示不接管
     */
    class_1269 interact(class_1657 player, class_1937 world, class_1268 hand, class_1297 entity,
            class_3966 hitResult);
}
