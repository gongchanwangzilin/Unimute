package net.fabricmc.fabric.api.client.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_310;

/**
 * 上游 {@code fabric-lifecycle-events-v1 0.92.2}（Minecraft 1.20.1）的 {@code ClientLifecycleEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>两个事件对象加两个嵌套接口，逐字取自 {@code javap -p -s}：
 * {@code CLIENT_STARTED}（{@code onClientStarted(class_310)}）与
 * {@code CLIENT_STOPPING}（{@code onClientStopping(class_310)}）。上游还有 {@code CLIENT_STOPPED} 之外的
 * 生命周期项吗——没有：这个类只有这两项，别按 Server 侧的四个去补。
 *
 * <h2>数组语义</h2>
 *
 * <p>void 回调：按注册顺序调用全部监听器，不提前终止、不吞异常。启动阶段的异常必须原样冒出来——
 * 那时候吞掉它，玩家看到的是「游戏起来了但某个模组像没装」，比直接崩更难查。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有在这两个时刻调 {@code invoker()}：订阅会被收下，回调一次都不会发生，
 * 启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public final class ClientLifecycleEvents {

    private ClientLifecycleEvents() {
    }

    /** 客户端完成初始化、进入主循环之前。 */
    public static final Event<ClientStarted> CLIENT_STARTED = EventFactory.createArrayBacked(ClientStarted.class,
            listeners -> client -> {
                for (ClientStarted listener : listeners) {
                    listener.onClientStarted(client);
                }
            });

    /** 客户端开始关闭。 */
    public static final Event<ClientStopping> CLIENT_STOPPING = EventFactory.createArrayBacked(
            ClientStopping.class,
            listeners -> client -> {
                for (ClientStopping listener : listeners) {
                    listener.onClientStopping(client);
                }
            });

    /** 客户端启动完成的回调。 */
    public interface ClientStarted {

        void onClientStarted(class_310 client);
    }

    /** 客户端开始关闭的回调。 */
    public interface ClientStopping {

        void onClientStopping(class_310 client);
    }
}
