package net.fabricmc.fabric.api.networking.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_3248;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的
 * {@code ServerLoginConnectionEvents}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、三个静态 {@code Event} 字段、三个嵌套接口
 * （{@code QueryStart} 的形参里有 {@link ServerLoginNetworking.LoginSynchronizer}）。
 *
 * <h2>对齐情况：三个事件对象与三个嵌套接口全部实现，无未实现成员</h2>
 *
 * <ul>
 *   <li>{@code INIT}——{@code onLoginInit(handler, server)}：登录处理器建立；</li>
 *   <li>{@code QUERY_START}——{@code onLoginStart(handler, server, sender, synchronizer)}：服务端开始发登录查询，
 *       模组在这里登记要问客户端的通道，并通过 synchronizer 挂住握手直到应答到达；</li>
 *   <li>{@code DISCONNECT}——{@code onLoginDisconnect(handler, server)}：登录阶段断开。</li>
 * </ul>
 *
 * <p>注意 {@code QUERY_START} 的方法名是 {@code onLoginStart}，而 {@code INIT} 的是 {@code onLoginInit}——
 * 两个名字不对称，照字节码抄的，改成对称会链接不上。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有服务端登录协议层，三个事件的 {@code invoker()} 目前无产品调用点：模组注册的回调不会执行。
 */
public final class ServerLoginConnectionEvents {

    private ServerLoginConnectionEvents() {
    }

    /** 登录处理器建立。 */
    public static final Event<Init> INIT = EventFactory.createArrayBacked(Init.class,
            listeners -> (handler, server) -> {
                for (Init listener : listeners) {
                    listener.onLoginInit(handler, server);
                }
            });

    /** 服务端开始发登录查询。 */
    public static final Event<QueryStart> QUERY_START = EventFactory.createArrayBacked(QueryStart.class,
            listeners -> (handler, server, sender, synchronizer) -> {
                for (QueryStart listener : listeners) {
                    listener.onLoginStart(handler, server, sender, synchronizer);
                }
            });

    /** 登录阶段断开。 */
    public static final Event<Disconnect> DISCONNECT = EventFactory.createArrayBacked(Disconnect.class,
            listeners -> (handler, server) -> {
                for (Disconnect listener : listeners) {
                    listener.onLoginDisconnect(handler, server);
                }
            });

    /** 登录处理器建立。 */
    public interface Init {

        void onLoginInit(class_3248 handler, MinecraftServer server);
    }

    /** 服务端开始发登录查询。 */
    public interface QueryStart {

        void onLoginStart(class_3248 handler, MinecraftServer server, PacketSender sender,
                ServerLoginNetworking.LoginSynchronizer synchronizer);
    }

    /** 登录阶段断开。 */
    public interface Disconnect {

        void onLoginDisconnect(class_3248 handler, MinecraftServer server);
    }
}
