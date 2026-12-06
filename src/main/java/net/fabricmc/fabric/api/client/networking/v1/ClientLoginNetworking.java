package net.fabricmc.fabric.api.client.networking.v1;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraft.class_310;
import net.minecraft.class_635;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code ClientLoginNetworking}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、五个静态成员、一个嵌套接口。
 *
 * <h2>对齐情况：五条成员全部按 B 栏拒绝</h2>
 *
 * <p>宿主没有客户端登录协议层，登记与查询都没有落地处，所以全部抛 {@code SHIM_MEMBER_UNIMPLEMENTED}。
 * 上游两条 {@code registerReceiver}/{@code unregisterReceiver} 在「不在登录阶段」时会抛
 * {@code IllegalStateException}；我们一律按缺口码抛——因为缺的是整个登录面，不在登录阶段
 * 只是其中一种情形，写成 {@code IllegalStateException} 会把「我们没有这块」说成「你调用时机不对」。
 */
public final class ClientLoginNetworking {

    private static final String OWNER = "ClientLoginNetworking";

    private ClientLoginNetworking() {
    }

    /** 按通道标识符登记全局应答器。<b>未实现</b>：缺登录阶段的通道注册表。 */
    public static boolean registerGlobalReceiver(class_2960 channel, LoginQueryRequestHandler handler) {
        throw unimplemented("registerGlobalReceiver(Identifier, LoginQueryRequestHandler)", channel);
    }

    /** 注销全局应答器。<b>未实现</b>：同上。 */
    public static LoginQueryRequestHandler unregisterGlobalReceiver(class_2960 channel) {
        throw unimplemented("unregisterGlobalReceiver(Identifier)", channel);
    }

    /** 已登记的全局通道。<b>未实现</b>：空集会被读成「一个都没有」。 */
    public static Set<class_2960> getGlobalReceivers() {
        throw unimplemented("getGlobalReceivers()", null);
    }

    /** 登记当前登录连接的应答器。<b>未实现</b>：缺按连接的登录应答表。 */
    public static boolean registerReceiver(class_2960 channel, LoginQueryRequestHandler handler) {
        throw unimplemented("registerReceiver(Identifier, LoginQueryRequestHandler)", channel);
    }

    /** 注销当前登录连接的应答器。<b>未实现</b>：同上。 */
    public static LoginQueryRequestHandler unregisterReceiver(class_2960 channel) {
        throw unimplemented("unregisterReceiver(Identifier)", channel);
    }

    /** 唯一的拒绝出口。 */
    private static UnsupportedOperationException unimplemented(String member, class_2960 channel) {
        String subject = OWNER + "#" + member;
        String capability = "登录阶段的通道收发（通道注册表 + 登录查询应答）";
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented("fabric", subject, capability);
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " " + subject + " 需要" + capability + "，宿主还没有这一块，因此不实现"
                        + (channel == null ? "" : "（channel=" + channel + "）")
                        + "。这里不返回「已登记 / 空集」：模组会把它们当成事实继续走。");
    }

    /** 登录查询的应答器（模组实现）：给一个应答，或给 {@code null} 表示「不认识这个查询」。 */
    public interface LoginQueryRequestHandler {

        CompletableFuture<class_2540> receive(class_310 client, class_635 handler, class_2540 buf,
                Consumer<io.netty.util.concurrent.GenericFutureListener<? extends io.netty.util.concurrent.Future<? super Void>>> listenerConsumer);
    }
}
