package net.fabricmc.fabric.api.client.networking.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.class_310;
import net.minecraft.class_634;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code ClientPlayConnectionEvents}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、三个静态 {@code Event} 字段、三个嵌套接口。
 *
 * <h2>对齐情况：三个事件对象与三个嵌套接口全部实现，无未实现成员</h2>
 *
 * <ul>
 *   <li>{@code INIT}——{@code onPlayInit(handler, client)}：连接刚建立；</li>
 *   <li>{@code JOIN}——{@code onPlayReady(handler, sender, client)}：客户端已进世界；</li>
 *   <li>{@code DISCONNECT}——{@code onPlayDisconnect(handler, client)}：断开。</li>
 * </ul>
 *
 * <p>三者都是 void 回调，按注册顺序调用全部监听器、不提前结束。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有客户端网络层，三个事件的 {@code invoker()} 目前无产品调用点：模组注册的回调不会执行。
 */
public final class ClientPlayConnectionEvents {

    private ClientPlayConnectionEvents() {
    }

    /** 连接刚建立。 */
    public static final Event<Init> INIT = EventFactory.createArrayBacked(Init.class,
            listeners -> (handler, client) -> {
                for (Init listener : listeners) {
                    listener.onPlayInit(handler, client);
                }
            });

    /** 客户端已进世界。 */
    public static final Event<Join> JOIN = EventFactory.createArrayBacked(Join.class,
            listeners -> (handler, sender, client) -> {
                for (Join listener : listeners) {
                    listener.onPlayReady(handler, sender, client);
                }
            });

    /** 断开。 */
    public static final Event<Disconnect> DISCONNECT = EventFactory.createArrayBacked(Disconnect.class,
            listeners -> (handler, client) -> {
                for (Disconnect listener : listeners) {
                    listener.onPlayDisconnect(handler, client);
                }
            });

    /** 连接刚建立。 */
    public interface Init {

        void onPlayInit(class_634 handler, class_310 client);
    }

    /** 客户端已进世界。 */
    public interface Join {

        void onPlayReady(class_634 handler, PacketSender sender, class_310 client);
    }

    /** 断开。 */
    public interface Disconnect {

        void onPlayDisconnect(class_634 handler, class_310 client);
    }
}
