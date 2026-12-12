package net.fabricmc.fabric.api.client.networking.v1;

import java.util.Objects;
import java.util.Set;
import net.fabricmc.fabric.api.networking.v1.FabricPacket;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.fabricmc.fabric.api.networking.v1.PacketType;
import net.minecraft.class_2540;
import net.minecraft.class_2596;
import net.minecraft.class_2792;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的
 * {@code ClientPlayNetworking}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}。上游是 {@code final class}、私有构造器、17 个静态成员。
 *
 * <h2>对齐情况：成员一个不少，实现全部按 B 栏拒绝</h2>
 *
 * <p>这个类<b>没有一条成员被实现</b>，因为它的能力只有一项——「客户端 play 阶段的通道收发」，
 * 而宿主连网络层都还没有：没有连接侧的 {@code NetworkAddon}、没有全局接收器注册表、
 * 没有 C2S 组包面。所以每条成员都在调用点按 {@code SHIM_MEMBER_UNIMPLEMENTED} 抛，
 * 消息里点名缺的是哪一块，并同时写一行缺口台账。
 *
 * <p><b>为什么不「登记成功」了事</b>：上游 {@code registerGlobalReceiver} 返回 {@code true}
 * 表示「这次登记是新的」。对一个永远不会收到包的宿主来说，返回 {@code true} 是给模组一个
 * 「你已接上」的假答案——玩家看到的是「功能没反应，日志里什么都没有」，而模组作者会去查自己的代码。
 * 缺口台账 + 抛出点是我们唯一能给出的真话。
 *
 * <h2>逐成员</h2>
 *
 * <ul>
 *   <li>{@code registerGlobalReceiver(Identifier, PlayChannelHandler)} 与
 *       {@code registerGlobalReceiver(PacketType, PlayPacketHandler)}——<b>拒绝</b>，缺
 *       「全局接收器注册表」。</li>
 *   <li>{@code unregisterGlobalReceiver} 两条——<b>拒绝</b>，同上。</li>
 *   <li>{@code getGlobalReceivers()}——<b>拒绝</b>：空集会被读成「一个接收器都没有」，
 *       那是在替所有模组答一个它们并没有答的问题。</li>
 *   <li>{@code registerReceiver} / {@code unregisterReceiver} 各两条——<b>拒绝</b>，缺
 *       「按连接的接收器表」。</li>
 *   <li>{@code getReceived()} / {@code getSendable()} / {@code canSend(Identifier)}——<b>拒绝</b>：
 *       上游语义依赖「当前连接对端宣告过的通道」，我们没有连接。</li>
 *   <li>{@code canSend(PacketType)}——<b>按上游字节码转发</b>到 {@code canSend(getId())}，于是同样拒绝，
 *       但拒绝点与上游一样落在通道那一条上（不是另起一套判断）。</li>
 *   <li>{@code createC2SPacket(Identifier, PacketByteBuf)}——<b>拒绝</b>，缺「C2S 自定义载荷组包」。
 *       上游委托 {@code ClientNetworkingImpl.createPlayC2SPacket}，那里面要按通道登记表选具体包类。</li>
 *   <li>{@code getSender()}——<b>拒绝</b>，缺「连接侧的 {@code PacketSender} 实例」。上游在不在世界里时抛
 *       {@code IllegalStateException("Cannot get packet sender when not in game!")}；我们两种情形都按缺口码抛，
 *       因为缺的是网络层本身，不在世界里也不是唯一缘由，写成 {@code IllegalStateException} 会把
 *       「我们没有这块」说成「你调用时机不对」。</li>
 *   <li>{@code send(Identifier, PacketByteBuf)}——<b>拒绝</b>，缺发送通道。</li>
 *   <li>{@code send(T extends FabricPacket)}——<b>按上游字节码先做两步 requireNonNull、写出缓冲、
 *       再转发到 {@code send(id, buf)}</b>（消息文本 {@code Packet cannot be null} /
 *       {@code Packet#getType cannot return null} 照抄），所以它最终在 {@code send} 上拒绝。</li>
 * </ul>
 *
 * <p>两个嵌套接口 {@link PlayChannelHandler}、{@link PlayPacketHandler} 是模组要实现的东西，
 * 已按字节完整声明（模组自己的接收器实现它们，与本类是否实现收发无关）。
 */
public final class ClientPlayNetworking {

    /** 缺口主体名：消息与台账共用一处，避免 17 条各写一套措辞。 */
    private static final String OWNER = "ClientPlayNetworking";

    private ClientPlayNetworking() {
    }

    /** 按通道标识符登记全局接收器。<b>未实现</b>：缺全局接收器注册表。 */
    public static boolean registerGlobalReceiver(class_2960 channel, PlayChannelHandler handler) {
        throw unimplemented("registerGlobalReceiver(Identifier, PlayChannelHandler)", channel,
                "全局接收器注册表（GlobalReceiverRegistry）");
    }

    /** 按包类型登记全局接收器。<b>未实现</b>：同第一条。 */
    public static <T extends FabricPacket> boolean registerGlobalReceiver(PacketType<T> type,
            PlayPacketHandler<T> handler) {
        throw unimplemented("registerGlobalReceiver(PacketType, PlayPacketHandler)",
                type == null ? null : type.getId(), "全局接收器注册表（GlobalReceiverRegistry）");
    }

    /** 注销全局接收器。<b>未实现</b>：同第一条。 */
    public static PlayChannelHandler unregisterGlobalReceiver(class_2960 channel) {
        throw unimplemented("unregisterGlobalReceiver(Identifier)", channel,
                "全局接收器注册表（GlobalReceiverRegistry）");
    }

    /** 按包类型注销全局接收器。<b>未实现</b>：同第一条。 */
    public static <T extends FabricPacket> PlayPacketHandler<T> unregisterGlobalReceiver(PacketType<T> type) {
        throw unimplemented("unregisterGlobalReceiver(PacketType)",
                type == null ? null : type.getId(), "全局接收器注册表（GlobalReceiverRegistry）");
    }

    /** 已登记的全局通道。<b>未实现</b>：空集会被读成「一个都没有」。 */
    public static Set<class_2960> getGlobalReceivers() {
        throw unimplemented("getGlobalReceivers()", null, "全局接收器注册表（GlobalReceiverRegistry）");
    }

    /** 按通道标识符登记当前连接的接收器。<b>未实现</b>：缺按连接的接收器表。 */
    public static boolean registerReceiver(class_2960 channel, PlayChannelHandler handler) {
        throw unimplemented("registerReceiver(Identifier, PlayChannelHandler)", channel,
                "按连接的接收器表（ClientPlayNetworkAddon）");
    }

    /** 按包类型登记当前连接的接收器。<b>未实现</b>：同上。 */
    public static <T extends FabricPacket> boolean registerReceiver(PacketType<T> type,
            PlayPacketHandler<T> handler) {
        throw unimplemented("registerReceiver(PacketType, PlayPacketHandler)",
                type == null ? null : type.getId(), "按连接的接收器表（ClientPlayNetworkAddon）");
    }

    /** 注销当前连接的接收器。<b>未实现</b>：同上。 */
    public static PlayChannelHandler unregisterReceiver(class_2960 channel) {
        throw unimplemented("unregisterReceiver(Identifier)", channel,
                "按连接的接收器表（ClientPlayNetworkAddon）");
    }

    /** 按包类型注销当前连接的接收器。<b>未实现</b>：同上。 */
    public static <T extends FabricPacket> PlayPacketHandler<T> unregisterReceiver(PacketType<T> type) {
        throw unimplemented("unregisterReceiver(PacketType)",
                type == null ? null : type.getId(), "按连接的接收器表（ClientPlayNetworkAddon）");
    }

    /** 对端宣告可发的通道。<b>未实现</b>：我们没有连接，谈不上对端宣告。 */
    public static Set<class_2960> getReceived() {
        throw unimplemented("getReceived()", null, "连接与通道宣告（ClientPlayNetworkAddon）");
    }

    /** 本端可发的通道。<b>未实现</b>：同上。 */
    public static Set<class_2960> getSendable() {
        throw unimplemented("getSendable()", null, "连接与通道宣告（ClientPlayNetworkAddon）");
    }

    /** 这个通道现在能不能发。<b>未实现</b>：判据是对端宣告，我们没有连接。 */
    public static boolean canSend(class_2960 channel) {
        throw unimplemented("canSend(Identifier)", channel, "连接与通道宣告（ClientPlayNetworkAddon）");
    }

    /** 按包类型问能不能发：上游字节码就是转发到通道那条，这里照做（拒绝点因此与上游同一条）。 */
    public static boolean canSend(PacketType<?> type) {
        return canSend(type.getId());
    }

    /** 组一个 C2S 自定义载荷包。<b>未实现</b>：缺按通道登记表选包类的组包面。 */
    public static class_2596<class_2792> createC2SPacket(class_2960 channel, class_2540 payload) {
        throw unimplemented("createC2SPacket(Identifier, PacketByteBuf)", channel,
                "C2S 自定义载荷组包（ClientNetworkingImpl#createPlayC2SPacket）");
    }

    /** 当前连接的发送器。<b>未实现</b>：缺连接侧的 {@code PacketSender} 实例。 */
    public static PacketSender getSender() {
        throw unimplemented("getSender()", null, "连接侧的 PacketSender 实例（ClientPlayNetworkAddon）");
    }

    /** 发一个包。<b>未实现</b>：缺发送通道。 */
    public static void send(class_2960 channel, class_2540 payload) {
        throw unimplemented("send(Identifier, PacketByteBuf)", channel,
                "客户端发送通道（Connection#send）");
    }

    /**
     * 发一个 {@code FabricPacket}：上游字节码先 two-step requireNonNull、写出缓冲，
     * 再转发到 {@code send(id, buf)}。这条我们把前置部分照做，于是拒绝落在 {@link #send} 上。
     */
    public static <T extends FabricPacket> void send(T packet) {
        Objects.requireNonNull(packet, "Packet cannot be null");
        Objects.requireNonNull(packet.getType(), "Packet#getType cannot return null");
        class_2540 buf = new class_2540(io.netty.buffer.Unpooled.buffer());
        packet.write(buf);
        send(packet.getType().getId(), buf);
    }

    /**
     * 唯一的拒绝出口：先记缺口台账（同一个码、点名缺哪块能力），再抛出给调用点。
     *
     * <p>十七个成员各自写一遍抛出语句会漂成十七套措辞，报表就按「同一个码、十七种说法」出现。
     */
    private static UnsupportedOperationException unimplemented(String member, class_2960 channel,
            String capability) {
        String subject = OWNER + "#" + member;
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented("fabric", subject, capability);
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " " + subject + " 需要" + capability + "，宿主还没有这一块，因此不实现"
                        + (channel == null ? "" : "（channel=" + channel + "）")
                        + "。这里不返回「已登记 / 空集 / false」：模组会把它们当成事实继续走。");
    }

    /** 上游 {@code ClientPlayNetworking.PlayChannelHandler}：按通道标识符收包（{@code abstract}，模组实现）。 */
    public interface PlayChannelHandler {

        void receive(net.minecraft.class_310 client, net.minecraft.class_634 handler, class_2540 buf,
                PacketSender sender);
    }

    /** 上游 {@code ClientPlayNetworking.PlayPacketHandler}：按包类型收包（{@code abstract}，模组实现）。 */
    public interface PlayPacketHandler<T extends FabricPacket> {

        void receive(T packet, net.minecraft.class_746 player, PacketSender sender);
    }
}
