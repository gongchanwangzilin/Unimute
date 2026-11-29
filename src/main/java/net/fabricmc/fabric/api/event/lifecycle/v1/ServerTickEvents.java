package net.fabricmc.fabric.api.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_3218;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-lifecycle-events-v1 0.92.12}（Minecraft 1.20.1）的 {@code ServerTickEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面四个事件对象加四个嵌套接口，全部实现，无未实现成员；签名逐字取自
 * {@code fabric-lifecycle-events-v1-0.92.12.jar} 的 {@code javap} 输出：
 *
 * <ul>
 *   <li>{@code START_SERVER_TICK}：{@code onStartTick(MinecraftServer)}，每个服务端 tick 开始；</li>
 *   <li>{@code END_SERVER_TICK}：{@code onEndTick(MinecraftServer)}，每个服务端 tick 结束；</li>
 *   <li>{@code START_WORLD_TICK}：{@code onStartTick(ServerWorld)}，每个世界 tick 开始；</li>
 *   <li>{@code END_WORLD_TICK}：{@code onEndTick(ServerWorld)}，每个世界 tick 结束。</li>
 * </ul>
 *
 * <h2>数组语义</h2>
 *
 * <p>四个都是 void 回调：每个 tick 按注册顺序调用全部监听器，不提前终止。tick 事件在每个 tick 都发生，
 * 一条监听器抛异常会打断整个 tick 循环——所以这里不吞任何异常，让它在游戏日志里露出来，而不是变成
 * 「跑得慢但不知道原因」。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public final class ServerTickEvents {

    private ServerTickEvents() {
    }

    /** 每个服务端 tick 开始。 */
    public static final Event<StartTick> START_SERVER_TICK = EventFactory.createArrayBacked(StartTick.class,
            listeners -> server -> {
                for (StartTick listener : listeners) {
                    listener.onStartTick(server);
                }
            });

    /** 每个服务端 tick 结束。 */
    public static final Event<EndTick> END_SERVER_TICK = EventFactory.createArrayBacked(EndTick.class,
            listeners -> server -> {
                for (EndTick listener : listeners) {
                    listener.onEndTick(server);
                }
            });

    /** 每个世界 tick 开始。 */
    public static final Event<StartWorldTick> START_WORLD_TICK = EventFactory.createArrayBacked(StartWorldTick.class,
            listeners -> world -> {
                for (StartWorldTick listener : listeners) {
                    listener.onStartTick(world);
                }
            });

    /** 每个世界 tick 结束。 */
    public static final Event<EndWorldTick> END_WORLD_TICK = EventFactory.createArrayBacked(EndWorldTick.class,
            listeners -> world -> {
                for (EndWorldTick listener : listeners) {
                    listener.onEndTick(world);
                }
            });

    /** 服务端 tick 开始。 */
    public interface StartTick {

        void onStartTick(MinecraftServer server);
    }

    /** 服务端 tick 结束。 */
    public interface EndTick {

        void onEndTick(MinecraftServer server);
    }

    /** 世界 tick 开始。 */
    public interface StartWorldTick {

        void onStartTick(class_3218 world);
    }

    /** 世界 tick 结束。 */
    public interface EndWorldTick {

        void onEndTick(class_3218 world);
    }
}
