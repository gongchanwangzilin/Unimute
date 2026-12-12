package net.fabricmc.fabric.api.networking.v1;

import java.util.Set;
import java.util.concurrent.Future;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraft.class_3248;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code ServerLoginNetworking}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、六个静态成员、两个嵌套接口。
 *
 * <h2>对齐情况：成员一个不少，实现全部按 B 栏拒绝</h2>
 *
 * <p>登录阶段的通道收发是宿主完全没有的一块（没有登录协议层、没有通道注册表），所以六条成员全部按
 * {@code SHIM_MEMBER_UNIMPLEMENTED} 抛，消息点名缺的能力，并同时写一行缺口台账。包括
 * {@link #getServer(class_3248)}：上游经 mixin 访问器 {@code ServerLoginNetworkHandlerAccessor#getServer()}
 * 读处理器里的服务端，我们改不了原版字节码，也没有等价的公开入口——写成 {@code null} 会让调用方
 * 在解引用时炸在别处，比在这里抛更难查。
 *
 * <p><b>为什么不「登记成功」</b>：登录查询的唯一用途就是服务端问、客户端答。收下配置却在握手时什么都不发，
 * 玩家看到的是「服务器连不上/卡在登录」，而日志里没有一行。
 */
public final class ServerLoginNetworking {

    private static final String OWNER = "ServerLoginNetworking";

    private ServerLoginNetworking() {
    }

    /** 按通道标识符登记全局接收器。<b>未实现</b>：缺登录阶段的通道注册表。 */
    public static boolean registerGlobalReceiver(class_2960 channel, LoginQueryResponseHandler handler) {
        throw unimplemented("registerGlobalReceiver(Identifier, LoginQueryResponseHandler)", channel);
    }

    /** 注销全局接收器。<b>未实现</b>：同上。 */
    public static LoginQueryResponseHandler unregisterGlobalReceiver(class_2960 channel) {
        throw unimplemented("unregisterGlobalReceiver(Identifier)", channel);
    }

    /** 已登记的全局通道。<b>未实现</b>：空集会被读成「一个都没有」。 */
    public static Set<class_2960> getGlobalReceivers() {
        throw unimplemented("getGlobalReceivers()", null);
    }

    /** 按连接登记接收器。<b>未实现</b>：缺按连接的登录接收器表。 */
    public static boolean registerReceiver(class_3248 handler, class_2960 channel,
            LoginQueryResponseHandler playHandler) {
        throw unimplemented("registerReceiver(ServerLoginNetworkHandler, Identifier, LoginQueryResponseHandler)",
                channel);
    }

    /** 按连接注销接收器。<b>未实现</b>：同上。 */
    public static LoginQueryResponseHandler unregisterReceiver(class_3248 handler, class_2960 channel) {
        throw unimplemented("unregisterReceiver(ServerLoginNetworkHandler, Identifier)", channel);
    }

    /** 这条登录连接属于哪个服务端。<b>未实现</b>：上游经 mixin 访问器读处理器里的字段。 */
    public static MinecraftServer getServer(class_3248 handler) {
        throw unimplemented("getServer(ServerLoginNetworkHandler)", null);
    }

    /** 唯一的拒绝出口。 */
    private static UnsupportedOperationException unimplemented(String member, class_2960 channel) {
        String subject = OWNER + "#" + member;
        String capability = "登录阶段的通道收发（通道注册表 + 登录查询/应答）";
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented("fabric", subject, capability);
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " " + subject + " 需要" + capability + "，宿主还没有这一块，因此不实现"
                        + (channel == null ? "" : "（channel=" + channel + "）")
                        + "。这里不返回「已登记 / 空集 / null」：模组会把它们当成事实继续走。");
    }

    /** 同步屏障：把一个登录期任务挂进「等它完成再继续」的队列。 */
    public interface LoginSynchronizer {

        void waitFor(Future<?> future);
    }

    /** 登录查询的应答处理（模组实现）。 */
    public interface LoginQueryResponseHandler {

        void receive(MinecraftServer server, class_3248 handler, boolean understood, class_2540 buf,
                LoginSynchronizer synchronizer, PacketSender sender);
    }
}
