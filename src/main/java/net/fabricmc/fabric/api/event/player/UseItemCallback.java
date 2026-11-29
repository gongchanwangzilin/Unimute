package net.fabricmc.fabric.api.event.player;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_1268;
import net.minecraft.class_1269;
import net.minecraft.class_1271;
import net.minecraft.class_1657;
import net.minecraft.class_1799;
import net.minecraft.class_1937;

/**
 * 上游 {@code fabric-api 0.92.12}（Minecraft 1.20.1）的 {@code UseItemCallback}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面两项：{@code EVENT} 与 {@code interact(player, world, hand)}，两项都已实现；无未实现成员。
 * 签名逐字取自 {@code fabric-events-interaction-v0-0.92.12.jar} 的 {@code javap} 输出：返回类型是
 * {@code class_1271<class_1799>}（物品栈的动作结果），不是 {@code class_1269}。
 *
 * <h2>数组语义</h2>
 *
 * <p>逐个监听器调用，取结果的 {@code getResult()} 判是否 {@code PASS}；第一个非 {@code PASS} 的整条结果
 * （含它带的物品栈）终止并采用。无监听器、或全部返回 {@code PASS} 时，结果是 {@code pass(手上那一栈)}——
 * 与上游一致：把「没人接管」表示成带着当前手持栈的 {@code PASS}，而不是返回 {@code null}。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public interface UseItemCallback {

    Event<UseItemCallback> EVENT = EventFactory.createArrayBacked(UseItemCallback.class,
            listeners -> (player, world, hand) -> {
                for (UseItemCallback listener : listeners) {
                    class_1271<class_1799> result = listener.interact(player, world, hand);
                    if (result.method_5467() != class_1269.field_5811) {
                        return result;
                    }
                }
                return new class_1271<>(class_1269.field_5811, player.method_5998(hand));
            });

    /**
     * @param player 使用物品的玩家
     * @param world  发生的世界
     * @param hand   出手的那只手
     * @return 带物品栈的动作结果；{@code PASS} 表示不接管
     */
    class_1271<class_1799> interact(class_1657 player, class_1937 world, class_1268 hand);
}
