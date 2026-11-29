package net.fabricmc.fabric.api.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_3222;
import net.minecraft.class_6860;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-lifecycle-events-v1 0.92.12}（Minecraft 1.20.1）的 {@code ServerLifecycleEvents}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面七个事件对象加七个嵌套接口，全部实现，无未实现成员；签名逐字取自
 * {@code fabric-lifecycle-events-v1-0.92.12.jar} 的 {@code javap} 输出：
 *
 * <ul>
 *   <li>{@code SERVER_STARTING} / {@code SERVER_STARTED} / {@code SERVER_STOPPING} / {@code SERVER_STOPPED}：
 *       {@code onServer*(MinecraftServer)}；</li>
 *   <li>{@code SYNC_DATA_PACK_CONTENTS}：{@code onSyncDataPackContents(ServerPlayerEntity, boolean)}；</li>
 *   <li>{@code START_DATA_PACK_RELOAD}：{@code startDataPackReload(MinecraftServer, class_6860)}；</li>
 *   <li>{@code END_DATA_PACK_RELOAD}：{@code endDataPackReload(MinecraftServer, class_6860, boolean)}。</li>
 * </ul>
 *
 * <p>两个数据包事件的第二个形参在上游 jar 里就是 intermediary {@code class_6860}（一个接口）。此处照抄这个名字，
 * 不替它猜 mojmap 名：模组字节码引用的正是 {@code class_6860}，写成别的名字会让重载回调不匹配。
 *
 * <h2>数组语义</h2>
 *
 * <p>七个事件全部是 void 回调：按注册顺序调用<b>每一个</b>监听器，不提前终止，也不吞其中一个的异常——
 * 生命周期通知没有「谁先返回谁说了算」的语义。
 *
 * <h2>派发点</h2>
 *
 * <p>宿主还没有真实派发点：订阅会被记下来，回调一次都不会发生，启动摘要里以 {@code DEBT … EVENT_UNMAPPED} 说明。
 */
public final class ServerLifecycleEvents {

    private ServerLifecycleEvents() {
    }

    /** 服务端即将开始启动。 */
    public static final Event<ServerStarting> SERVER_STARTING = EventFactory.createArrayBacked(
            ServerStarting.class,
            listeners -> server -> {
                for (ServerStarting listener : listeners) {
                    listener.onServerStarting(server);
                }
            });

    /** 服务端已经启动完成。 */
    public static final Event<ServerStarted> SERVER_STARTED = EventFactory.createArrayBacked(
            ServerStarted.class,
            listeners -> server -> {
                for (ServerStarted listener : listeners) {
                    listener.onServerStarted(server);
                }
            });

    /** 服务端开始停止。 */
    public static final Event<ServerStopping> SERVER_STOPPING = EventFactory.createArrayBacked(
            ServerStopping.class,
            listeners -> server -> {
                for (ServerStopping listener : listeners) {
                    listener.onServerStopping(server);
                }
            });

    /** 服务端已经停止。 */
    public static final Event<ServerStopped> SERVER_STOPPED = EventFactory.createArrayBacked(
            ServerStopped.class,
            listeners -> server -> {
                for (ServerStopped listener : listeners) {
                    listener.onServerStopped(server);
                }
            });

    /** 数据包内容同步给某个玩家之后。 */
    public static final Event<SyncDataPackContents> SYNC_DATA_PACK_CONTENTS = EventFactory.createArrayBacked(
            SyncDataPackContents.class,
            listeners -> (player, joined) -> {
                for (SyncDataPackContents listener : listeners) {
                    listener.onSyncDataPackContents(player, joined);
                }
            });

    /** 数据包重载开始。 */
    public static final Event<StartDataPackReload> START_DATA_PACK_RELOAD = EventFactory.createArrayBacked(
            StartDataPackReload.class,
            listeners -> (server, dataPackSettings) -> {
                for (StartDataPackReload listener : listeners) {
                    listener.startDataPackReload(server, dataPackSettings);
                }
            });

    /** 数据包重载结束。 */
    public static final Event<EndDataPackReload> END_DATA_PACK_RELOAD = EventFactory.createArrayBacked(
            EndDataPackReload.class,
            listeners -> (server, dataPackSettings, success) -> {
                for (EndDataPackReload listener : listeners) {
                    listener.endDataPackReload(server, dataPackSettings, success);
                }
            });

    /** 服务端即将启动。 */
    public interface ServerStarting {

        void onServerStarting(MinecraftServer server);
    }

    /** 服务端已启动。 */
    public interface ServerStarted {

        void onServerStarted(MinecraftServer server);
    }

    /** 服务端开始停止。 */
    public interface ServerStopping {

        void onServerStopping(MinecraftServer server);
    }

    /** 服务端已停止。 */
    public interface ServerStopped {

        void onServerStopped(MinecraftServer server);
    }

    /** 数据包内容已同步给玩家。 */
    public interface SyncDataPackContents {

        /**
         * @param player 收到同步的玩家
         * @param joined 是否发生在玩家刚进服时
         */
        void onSyncDataPackContents(class_3222 player, boolean joined);
    }

    /** 数据包重载开始。 */
    public interface StartDataPackReload {

        void startDataPackReload(MinecraftServer server, class_6860 dataPackSettings);
    }

    /** 数据包重载结束。 */
    public interface EndDataPackReload {

        /**
         * @param success 重载是否成功
         */
        void endDataPackReload(MinecraftServer server, class_6860 dataPackSettings, boolean success);
    }
}
