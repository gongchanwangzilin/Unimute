package net.fabricmc.fabric.api.networking.v1;

import java.util.List;
import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_2960;
import net.minecraft.class_3244;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code S2CPlayChannelEvents}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、两个静态 {@code Event} 字段（{@code REGISTER}、
 * {@code UNREGISTER}）、两个嵌套接口，两者的回调形参依次是「网络处理器、发送器、服务端、通道列表」。
 *
 * <h2>对齐情况：两个事件对象与两个嵌套接口全部实现，无未实现成员</h2>
 *
 * <p>两者都是 void 回调，按注册顺序调用全部监听器、不提前结束（聚合由
 * {@link EventFactory#createArrayBacked} 完成）。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主没有服务端网络层，这两个事件的 {@code invoker()} 目前无产品调用点：模组注册的回调不会执行。
 * 它们与 {@code ServerPlayNetworking} 的缺口是同一块能力（通道注册表），一并记在「本次加载我们放弃了什么」里。
 */
public final class S2CPlayChannelEvents {

    private S2CPlayChannelEvents() {
    }

    /** 对端可发通道被登记时。 */
    public static final Event<Register> REGISTER = EventFactory.createArrayBacked(Register.class,
            listeners -> (handler, sender, server, channels) -> {
                for (Register listener : listeners) {
                    listener.onChannelRegister(handler, sender, server, channels);
                }
            });

    /** 对端可发通道被注销时。 */
    public static final Event<Unregister> UNREGISTER = EventFactory.createArrayBacked(Unregister.class,
            listeners -> (handler, sender, server, channels) -> {
                for (Unregister listener : listeners) {
                    listener.onChannelUnregister(handler, sender, server, channels);
                }
            });

    /** 通道被登记。 */
    public interface Register {

        void onChannelRegister(class_3244 handler, PacketSender sender, MinecraftServer server,
                List<class_2960> channels);
    }

    /** 通道被注销。 */
    public interface Unregister {

        void onChannelUnregister(class_3244 handler, PacketSender sender, MinecraftServer server,
                List<class_2960> channels);
    }
}
