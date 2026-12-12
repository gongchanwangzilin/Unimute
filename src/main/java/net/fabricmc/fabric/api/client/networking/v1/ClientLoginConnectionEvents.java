package net.fabricmc.fabric.api.client.networking.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_310;
import net.minecraft.class_635;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code ClientLoginConnectionEvents}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、三个静态 {@code Event} 字段、三个嵌套接口。
 *
 * <h2>对齐情况：三个事件对象与三个嵌套接口全部实现，无未实现成员</h2>
 *
 * <ul>
 *   <li>{@code INIT}——{@code onLoginStart(handler, client)}：登录包交换开始；</li>
 *   <li>{@code QUERY_START}——{@code onLoginQueryStart(handler, client)}：服务端开始向本端发登录查询；</li>
 *   <li>{@code DISCONNECT}——{@code onLoginDisconnect(handler, client)}：登录阶段断开。</li>
 * </ul>
 *
 * <p><b>方法名照字节码</b>：{@code INIT} 的方法叫 {@code onLoginStart}（不是 {@code onLoginInit}）——
 * 与 {@code ClientPlayConnectionEvents} 的 {@code onPlayInit} 不同名，写成对称名字会链接不上。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有客户端登录协议层，三个事件的 {@code invoker()} 目前无产品调用点：模组注册的回调不会执行。
 */
public final class ClientLoginConnectionEvents {

    private ClientLoginConnectionEvents() {
    }

    /** 登录包交换开始。 */
    public static final Event<Init> INIT = EventFactory.createArrayBacked(Init.class,
            listeners -> (handler, client) -> {
                for (Init listener : listeners) {
                    listener.onLoginStart(handler, client);
                }
            });

    /** 服务端开始发登录查询。 */
    public static final Event<QueryStart> QUERY_START = EventFactory.createArrayBacked(QueryStart.class,
            listeners -> (handler, client) -> {
                for (QueryStart listener : listeners) {
                    listener.onLoginQueryStart(handler, client);
                }
            });

    /** 登录阶段断开。 */
    public static final Event<Disconnect> DISCONNECT = EventFactory.createArrayBacked(Disconnect.class,
            listeners -> (handler, client) -> {
                for (Disconnect listener : listeners) {
                    listener.onLoginDisconnect(handler, client);
                }
            });

    /** 登录包交换开始。 */
    public interface Init {

        void onLoginStart(class_635 handler, class_310 client);
    }

    /** 服务端开始发登录查询。 */
    public interface QueryStart {

        void onLoginQueryStart(class_635 handler, class_310 client);
    }

    /** 登录阶段断开。 */
    public interface Disconnect {

        void onLoginDisconnect(class_635 handler, class_310 client);
    }
}
