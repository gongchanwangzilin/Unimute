package net.fabricmc.fabric.api.networking.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_1297;
import net.minecraft.class_3222;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code EntityTrackingEvents}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、两个静态 {@code Event} 字段
 * （{@code START_TRACKING}、{@code STOP_TRACKING}）、两个嵌套接口，回调形参都是「被追踪的实体 + 追踪它的玩家」。
 *
 * <h2>对齐情况：两个事件对象与两个嵌套接口全部实现，无未实现成员</h2>
 *
 * <p>两者都是 void 回调，按注册顺序调用全部监听器、不提前结束。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有服务端实体追踪表（{@code PlayerLookup.tracking(...)} 也因此按缺口码拒绝），
 * 所以这两个事件的 {@code invoker()} 目前没有产品调用点：模组注册的回调不会执行。
 * 缺口是同一块能力——「谁的追踪列表里进了谁」，没有它就没有准确的派发时机。
 */
public final class EntityTrackingEvents {

    private EntityTrackingEvents() {
    }

    /** 玩家开始追踪某个实体。 */
    public static final Event<StartTracking> START_TRACKING = EventFactory.createArrayBacked(StartTracking.class,
            listeners -> (entity, player) -> {
                for (StartTracking listener : listeners) {
                    listener.onStartTracking(entity, player);
                }
            });

    /** 玩家停止追踪某个实体。 */
    public static final Event<StopTracking> STOP_TRACKING = EventFactory.createArrayBacked(StopTracking.class,
            listeners -> (entity, player) -> {
                for (StopTracking listener : listeners) {
                    listener.onStopTracking(entity, player);
                }
            });

    /** 开始追踪。 */
    public interface StartTracking {

        void onStartTracking(class_1297 entity, class_3222 player);
    }

    /** 停止追踪。 */
    public interface StopTracking {

        void onStopTracking(class_1297 entity, class_3222 player);
    }
}
