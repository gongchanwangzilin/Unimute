package net.fabricmc.fabric.api.client.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_310;
import net.minecraft.class_638;

/**
 * 上游 {@code fabric-lifecycle-events-v1 2.2.22+1802ada577}（Minecraft 1.20.1）的 {@code ClientTickEvents}。
 *
 * <p><b>依据</b>：{@code fabric-lifecycle-events-v1-2.2.22+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、四个静态 {@code Event} 字段、四个嵌套接口。
 *
 * <h2>对齐情况</h2>
 *
 * <p><b>四个事件对象与四个嵌套接口全部实现，无未实现成员。</b>签名逐字取自上述 {@code javap} 输出：
 *
 * <ul>
 *   <li>{@code START_CLIENT_TICK}：{@code onStartTick(MinecraftClient class_310)}，每个客户端 tick 开始；</li>
 *   <li>{@code END_CLIENT_TICK}：{@code onEndTick(MinecraftClient class_310)}，每个客户端 tick 结束；</li>
 *   <li>{@code START_WORLD_TICK}：{@code onStartTick(ClientWorld class_638)}，每个客户端世界 tick 开始；</li>
 *   <li>{@code END_WORLD_TICK}：{@code onEndTick(ClientWorld class_638)}，每个客户端世界 tick 结束。</li>
 * </ul>
 *
 * <p>四个都是 void 回调：每个 tick 按注册顺序调用全部监听器，不提前终止（与同族的
 * {@code ServerTickEvents} 同一套数组语义，聚合由 {@link EventFactory#createArrayBacked} 完成）。
 * 一条监听器抛异常会打断整个 tick 循环——所以这里不吞任何异常，让它在游戏日志里露出来。
 *
 * <h2>派发点在哪（说清楚，不让人猜）</h2>
 *
 * <p>本类注册的监听器存在 {@link Event} 对象里，按数组语义聚合，{@link Event#invoker()} 就能把它们全部调一遍。
 * <b>当前宿主不调 {@code invoker()}</b>：客户端 tick 的派发走另一条路——宿主扫描模组字节里的
 * {@code ClientTickEvents.<PHASE>.register(...)}（{@code ClientHookScanner} → {@code ClientHook.TICK}），
 * 按「注册点 + 锚点 + 监听器」登记成绑定，再由 tick 派发点逐个解析并调用
 * （{@code ClientHooks#fireTick}，锚点常量 {@code START_CLIENT_TICK} / {@code END_CLIENT_TICK}）。
 *
 * <p>两条路并存<b>不是</b>「双份实现」：这条路上的 {@code Event} 是给模组看的公开面（注册必须成功、
 * 必须能读回监听器），那条路上的是宿主的派发器。它们各自的语义都在这里写明，读的人不需要去猜
 * 「注册了到底会不会被调用」。反过来说：宿主将来若改成调 {@code invoker()}，必须同时撤掉静态识别那条路，
 * 否则同一个监听器会被调两次——这条备注是给那次改动的。
 */
public final class ClientTickEvents {

    private ClientTickEvents() {
    }

    /** 每个客户端 tick 开始。 */
    public static final Event<StartTick> START_CLIENT_TICK = EventFactory.createArrayBacked(StartTick.class,
            listeners -> client -> {
                for (StartTick listener : listeners) {
                    listener.onStartTick(client);
                }
            });

    /** 每个客户端 tick 结束。 */
    public static final Event<EndTick> END_CLIENT_TICK = EventFactory.createArrayBacked(EndTick.class,
            listeners -> client -> {
                for (EndTick listener : listeners) {
                    listener.onEndTick(client);
                }
            });

    /** 每个客户端世界 tick 开始。 */
    public static final Event<StartWorldTick> START_WORLD_TICK = EventFactory.createArrayBacked(StartWorldTick.class,
            listeners -> world -> {
                for (StartWorldTick listener : listeners) {
                    listener.onStartTick(world);
                }
            });

    /** 每个客户端世界 tick 结束。 */
    public static final Event<EndWorldTick> END_WORLD_TICK = EventFactory.createArrayBacked(EndWorldTick.class,
            listeners -> world -> {
                for (EndWorldTick listener : listeners) {
                    listener.onEndTick(world);
                }
            });

    /** 客户端 tick 开始。 */
    public interface StartTick {

        void onStartTick(class_310 client);
    }

    /** 客户端 tick 结束。 */
    public interface EndTick {

        void onEndTick(class_310 client);
    }

    /** 客户端世界 tick 开始。 */
    public interface StartWorldTick {

        void onStartTick(class_638 world);
    }

    /** 客户端世界 tick 结束。 */
    public interface EndWorldTick {

        void onEndTick(class_638 world);
    }
}
