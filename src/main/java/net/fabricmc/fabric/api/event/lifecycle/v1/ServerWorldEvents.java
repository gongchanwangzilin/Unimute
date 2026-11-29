package net.fabricmc.fabric.api.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_3218;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-lifecycle-events-v1 0.92.12}（Minecraft 1.20.1）的 {@code ServerWorldEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面：{@code LOAD}、{@code UNLOAD} 两个事件对象与两个嵌套接口，全部实现，无未实现成员；
 * 签名逐字取自 {@code fabric-lifecycle-events-v1-0.92.12.jar} 的 {@code javap} 输出：
 * {@code onWorldLoad(MinecraftServer, class_3218)} 与 {@code onWorldUnload(MinecraftServer, class_3218)}。
 *
 * <h2>数组语义</h2>
 *
 * <p>void 通知，按注册顺序调用每一个监听器，不提前终止、不吞异常。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public final class ServerWorldEvents {

    private ServerWorldEvents() {
    }

    /** 世界被加载（含维度进入）。 */
    public static final Event<Load> LOAD = EventFactory.createArrayBacked(Load.class,
            listeners -> (server, world) -> {
                for (Load listener : listeners) {
                    listener.onWorldLoad(server, world);
                }
            });

    /** 世界被卸载。 */
    public static final Event<Unload> UNLOAD = EventFactory.createArrayBacked(Unload.class,
            listeners -> (server, world) -> {
                for (Unload listener : listeners) {
                    listener.onWorldUnload(server, world);
                }
            });

    /** 世界加载。 */
    public interface Load {

        void onWorldLoad(MinecraftServer server, class_3218 world);
    }

    /** 世界卸载。 */
    public interface Unload {

        void onWorldUnload(MinecraftServer server, class_3218 world);
    }
}
