package net.fabricmc.fabric.api.client.networking.v1;

import java.util.List;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.class_2960;
import net.minecraft.class_310;
import net.minecraft.class_634;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code C2SPlayChannelEvents}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、两个静态 {@code Event} 字段（{@code REGISTER}、
 * {@code UNREGISTER}）、两个嵌套接口，回调形参依次是「客户端网络处理器、发送器、客户端实例、通道列表」。
 *
 * <h2>对齐情况：两个事件对象与两个嵌套接口全部实现，无未实现成员</h2>
 *
 * <p>两者都是 void 回调，按注册顺序调用全部监听器、不提前结束。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有客户端网络层，{@code invoker()} 目前无产品调用点：模组注册的回调不会执行。
 */
public final class C2SPlayChannelEvents {

    private C2SPlayChannelEvents() {
    }

    /** 本端可发通道被登记时。 */
    public static final Event<Register> REGISTER = EventFactory.createArrayBacked(Register.class,
            listeners -> (handler, sender, client, channels) -> {
                for (Register listener : listeners) {
                    listener.onChannelRegister(handler, sender, client, channels);
                }
            });

    /** 本端可发通道被注销时。 */
    public static final Event<Unregister> UNREGISTER = EventFactory.createArrayBacked(Unregister.class,
            listeners -> (handler, sender, client, channels) -> {
                for (Unregister listener : listeners) {
                    listener.onChannelUnregister(handler, sender, client, channels);
                }
            });

    /** 通道被登记。 */
    public interface Register {

        void onChannelRegister(class_634 handler, PacketSender sender, class_310 client,
                List<class_2960> channels);
    }

    /** 通道被注销。 */
    public interface Unregister {

        void onChannelUnregister(class_634 handler, PacketSender sender, class_310 client,
                List<class_2960> channels);
    }
}
