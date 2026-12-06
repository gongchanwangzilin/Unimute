package net.fabricmc.fabric.api.client.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_310;
import net.minecraft.class_638;

/**
 * 上游 {@code fabric-lifecycle-events-v1 0.92.2}（Minecraft 1.20.1）的 {@code ClientTickEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>四个事件对象加四个嵌套接口，逐字取自该 jar 的 {@code javap -p -s}：
 * {@code START_CLIENT_TICK}/{@code END_CLIENT_TICK}（{@code class_310}）、
 * {@code START_WORLD_TICK}/{@code END_WORLD_TICK}（{@code class_638}）。
 * 四个嵌套接口都叫 {@code onStartTick}/{@code onEndTick}，靠形参类型区分——上游如此，
 * 换成不同的方法名会让模组的 {@code invokeinterface} 落空。
 *
 * <h2>数组语义</h2>
 *
 * <p>四个都是 void 回调：按注册顺序调用全部监听器，不提前终止，也不吞异常。tick 每 50 毫秒一次，
 * 一条监听器抛异常会打断那一 tick 的其余监听器——所以这里不 catch，让它在游戏日志里露出来，
 * 而不是变成「跑得慢但不知道原因」。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有把这两个锚点接到真实的 tick 上：{@code ClientHookScanner} 认得
 * {@code ClientTickEvents.<PHASE>.register(...)} 的字节形态并把监听器静态命名下来，
 * 但真正在每个 tick 调 {@code invoker()} 的那一步还没接。订阅会被收下，回调一次都不会发生，
 * 启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 * 白名单目前只覆盖 {@code START_CLIENT_TICK} 与 {@code END_CLIENT_TICK} 两个锚点；
 * {@code START_WORLD_TICK}/{@code END_WORLD_TICK} 会落成「锚点不在白名单里」的未映射条目——
 * 那是适配面不全（我方债），不是模组写错。
 */
public final class ClientTickEvents {

    private ClientTickEvents() {
    }

    /** 每个客户端 tick 开始之前。 */
    public static final Event<StartTick> START_CLIENT_TICK = EventFactory.createArrayBacked(StartTick.class,
            listeners -> client -> {
                for (StartTick listener : listeners) {
                    listener.onStartTick(client);
                }
            });

    /** 每个客户端 tick 结束之后。 */
    public static final Event<EndTick> END_CLIENT_TICK = EventFactory.createArrayBacked(EndTick.class,
            listeners -> client -> {
                for (EndTick listener : listeners) {
                    listener.onEndTick(client);
                }
            });

    /** 世界里每个 tick 开始之前。 */
    public static final Event<StartWorldTick> START_WORLD_TICK = EventFactory.createArrayBacked(
            StartWorldTick.class,
            listeners -> world -> {
                for (StartWorldTick listener : listeners) {
                    listener.onStartTick(world);
                }
            });

    /** 世界里每个 tick 结束之后。 */
    public static final Event<EndWorldTick> END_WORLD_TICK = EventFactory.createArrayBacked(EndWorldTick.class,
            listeners -> world -> {
                for (EndWorldTick listener : listeners) {
                    listener.onEndTick(world);
                }
            });

    /** 客户端 tick 开始时的回调。 */
    public interface StartTick {

        void onStartTick(class_310 client);
    }

    /** 客户端 tick 结束时的回调。 */
    public interface EndTick {

        void onEndTick(class_310 client);
    }

    /** 世界 tick 开始时的回调。 */
    public interface StartWorldTick {

        void onStartTick(class_638 world);
    }

    /** 世界 tick 结束时的回调。 */
    public interface EndWorldTick {

        void onEndTick(class_638 world);
    }
}
