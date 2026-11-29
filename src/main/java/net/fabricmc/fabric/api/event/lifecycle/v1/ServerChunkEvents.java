package net.fabricmc.fabric.api.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_2818;
import net.minecraft.class_3218;

/**
 * 上游 {@code fabric-lifecycle-events-v1 0.92.12}（Minecraft 1.20.1）的 {@code ServerChunkEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面：{@code CHUNK_LOAD}、{@code CHUNK_UNLOAD} 两个事件对象与两个嵌套接口，全部实现，
 * 无未实现成员；签名逐字取自 {@code fabric-lifecycle-events-v1-0.92.12.jar} 的 {@code javap} 输出：
 * {@code onChunkLoad(class_3218, class_2818)} 与 {@code onChunkUnload(class_3218, class_2818)}
 * （{@code class_2818} 是继承自 {@code class_2791} 的世界区块）。
 *
 * <p>这一版上游<b>没有</b> {@code ChunkData} 事件：0.92.12 的公开面里不存在，不凭空加。
 *
 * <h2>数组语义</h2>
 *
 * <p>void 通知，按注册顺序调用每一个监听器，不提前终止、不吞异常。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public final class ServerChunkEvents {

    private ServerChunkEvents() {
    }

    /** 区块加载完成。 */
    public static final Event<Load> CHUNK_LOAD = EventFactory.createArrayBacked(Load.class,
            listeners -> (world, chunk) -> {
                for (Load listener : listeners) {
                    listener.onChunkLoad(world, chunk);
                }
            });

    /** 区块卸载。 */
    public static final Event<Unload> CHUNK_UNLOAD = EventFactory.createArrayBacked(Unload.class,
            listeners -> (world, chunk) -> {
                for (Unload listener : listeners) {
                    listener.onChunkUnload(world, chunk);
                }
            });

    /** 区块加载。 */
    public interface Load {

        void onChunkLoad(class_3218 world, class_2818 chunk);
    }

    /** 区块卸载。 */
    public interface Unload {

        void onChunkUnload(class_3218 world, class_2818 chunk);
    }
}
