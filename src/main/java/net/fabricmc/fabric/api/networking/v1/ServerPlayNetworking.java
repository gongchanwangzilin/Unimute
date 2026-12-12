package net.fabricmc.fabric.api.networking.v1;

import java.util.Objects;
import java.util.Set;
import net.minecraft.class_2540;
import net.minecraft.class_2596;
import net.minecraft.class_2602;
import net.minecraft.class_2960;
import net.minecraft.class_3222;
import net.minecraft.class_3244;
import net.minecraft.server.MinecraftServer;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的
 * {@code ServerPlayNetworking}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}。上游 {@code final class}、私有构造器、21 个静态成员。
 *
 * <h2>对齐情况：三条已实现，其余按 B 栏拒绝</h2>
 *
 * <p><b>已实现（按上游字节码逐条照做）</b>：
 *
 * <ul>
 *   <li>{@code getServer(ServerPlayNetworkHandler)}——{@code requireNonNull(handler, "Network handler cannot be null")}
 *       之后读 {@code handler.field_14140.field_13995}（网络处理器 → 玩家 → 服务端）。两个字段在
 *       {@code libs/minecraft-1.20.1-intermediary.jar} 的 {@code javap -p} 里都是 public，不是猜的。</li>
 *   <li>{@code canSend(ServerPlayerEntity, PacketType)} 与 {@code canSend(ServerPlayNetworkHandler, PacketType)}
 *       ——上游字节码就是转发到 {@code canSend(…, getId())}，这里照做，于是拒绝点与上游落在同一条成员上。</li>
 *   <li>{@code send(ServerPlayerEntity, T extends FabricPacket)}——上游先做
 *       {@code Packet cannot be null} / {@code Packet#getType cannot return null} 两步 requireNonNull、
 *       写出缓冲，再转发到 {@code send(player, id, buf)}；前置部分照做。</li>
 * </ul>
 *
 * <p><b>按 {@code SHIM_MEMBER_UNIMPLEMENTED} 拒绝的成员</b>（缺的都是同一块：宿主没有服务端网络层）：
 * 两条 {@code registerGlobalReceiver}、两条 {@code unregisterGlobalReceiver}、{@code getGlobalReceivers}、
 * 两条 {@code registerReceiver}、两条 {@code unregisterReceiver}、两条 {@code getReceived}、
 * 两条 {@code getSendable}、两条 {@code canSend(…, Identifier)}、{@code createS2CPacket}、
 * 两条 {@code getSender}、{@code send(player, Identifier, PacketByteBuf)}。
 * 每一条的抛出点都点名缺的能力（全局接收器注册表 / 按连接的接收器表 / 通道宣告 / S2C 组包 / 发送通道 /
 * 连接侧 {@code PacketSender}），并同时写一行缺口台账。
 *
 * <p>不返回 {@code true}、不返回空集：那两种答案都会让模组以为「已经接上」，而玩家的世界里什么都收不到。
 */
public final class ServerPlayNetworking {

    private static final String OWNER = "ServerPlayNetworking";

    private ServerPlayNetworking() {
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

    /** 按连接登记接收器。<b>未实现</b>：缺按连接的接收器表。 */
    public static boolean registerReceiver(class_3244 handler, class_2960 channel, PlayChannelHandler playHandler) {
        throw unimplemented("registerReceiver(ServerPlayNetworkHandler, Identifier, PlayChannelHandler)", channel,
                "按连接的接收器表（ServerPlayNetworkAddon）");
    }

    /** 按连接与包类型登记接收器。<b>未实现</b>：同上。 */
    public static <T extends FabricPacket> boolean registerReceiver(class_3244 handler, PacketType<T> type,
            PlayPacketHandler<T> playHandler) {
        throw unimplemented("registerReceiver(ServerPlayNetworkHandler, PacketType, PlayPacketHandler)",
                type == null ? null : type.getId(), "按连接的接收器表（ServerPlayNetworkAddon）");
    }

    /** 注销按连接的接收器。<b>未实现</b>：同上。 */
    public static PlayChannelHandler unregisterReceiver(class_3244 handler, class_2960 channel) {
        throw unimplemented("unregisterReceiver(ServerPlayNetworkHandler, Identifier)", channel,
                "按连接的接收器表（ServerPlayNetworkAddon）");
    }

    /** 按连接与包类型注销接收器。<b>未实现</b>：同上。 */
    public static <T extends FabricPacket> PlayPacketHandler<T> unregisterReceiver(class_3244 handler,
            PacketType<T> type) {
        throw unimplemented("unregisterReceiver(ServerPlayNetworkHandler, PacketType)",
                type == null ? null : type.getId(), "按连接的接收器表（ServerPlayNetworkAddon）");
    }

    /** 这个玩家的连接宣告可收的通道。<b>未实现</b>：缺连接与通道宣告。 */
    public static Set<class_2960> getReceived(class_3222 player) {
        throw unimplemented("getReceived(ServerPlayerEntity)", null, "连接与通道宣告（ServerPlayNetworkAddon）");
    }

    /** 这条连接宣告可收的通道。<b>未实现</b>：同上。 */
    public static Set<class_2960> getReceived(class_3244 handler) {
        throw unimplemented("getReceived(ServerPlayNetworkHandler)", null,
                "连接与通道宣告（ServerPlayNetworkAddon）");
    }

    /** 这个玩家可发的通道。<b>未实现</b>：同上。 */
    public static Set<class_2960> getSendable(class_3222 player) {
        throw unimplemented("getSendable(ServerPlayerEntity)", null, "连接与通道宣告（ServerPlayNetworkAddon）");
    }

    /** 这条连接可发的通道。<b>未实现</b>：同上。 */
    public static Set<class_2960> getSendable(class_3244 handler) {
        throw unimplemented("getSendable(ServerPlayNetworkHandler)", null,
                "连接与通道宣告（ServerPlayNetworkAddon）");
    }

    /** 这个玩家现在能不能收到这个通道。<b>未实现</b>：判据是对端宣告，我们没有连接。 */
    public static boolean canSend(class_3222 player, class_2960 channel) {
        throw unimplemented("canSend(ServerPlayerEntity, Identifier)", channel,
                "连接与通道宣告（ServerPlayNetworkAddon）");
    }

    /** 按包类型问：上游字节码就是转发到通道那条，这里照做。 */
    public static boolean canSend(class_3222 player, PacketType<?> type) {
        return canSend(player, type.getId());
    }

    /** 这条连接现在能不能收到这个通道。<b>未实现</b>：同上。 */
    public static boolean canSend(class_3244 handler, class_2960 channel) {
        throw unimplemented("canSend(ServerPlayNetworkHandler, Identifier)", channel,
                "连接与通道宣告（ServerPlayNetworkAddon）");
    }

    /** 按包类型问（连接版）：转发到通道那条。 */
    public static boolean canSend(class_3244 handler, PacketType<?> type) {
        return canSend(handler, type.getId());
    }

    /** 组一个 S2C 自定义载荷包。<b>未实现</b>：缺按通道登记表选包类的组包面。 */
    public static class_2596<class_2602> createS2CPacket(class_2960 channel, class_2540 payload) {
        throw unimplemented("createS2CPacket(Identifier, PacketByteBuf)", channel,
                "S2C 自定义载荷组包（ServerNetworkingImpl#createPlayS2CPacket）");
    }

    /** 这个玩家的发送器。<b>未实现</b>：缺连接侧的 {@code PacketSender} 实例。 */
    public static PacketSender getSender(class_3222 player) {
        throw unimplemented("getSender(ServerPlayerEntity)", null,
                "连接侧的 PacketSender 实例（ServerPlayNetworkAddon）");
    }

    /** 这条连接的发送器。<b>未实现</b>：同上。 */
    public static PacketSender getSender(class_3244 handler) {
        throw unimplemented("getSender(ServerPlayNetworkHandler)", null,
                "连接侧的 PacketSender 实例（ServerPlayNetworkAddon）");
    }

    /** 给这个玩家发一个包。<b>未实现</b>：缺服务端发送通道。 */
    public static void send(class_3222 player, class_2960 channel, class_2540 payload) {
        throw unimplemented("send(ServerPlayerEntity, Identifier, PacketByteBuf)", channel,
                "服务端发送通道（ServerPlayNetworkHandler#sendPacket）");
    }

    /**
     * 给这个玩家发一个 {@code FabricPacket}：上游先做两步 requireNonNull、写出缓冲，
     * 再转发到 {@code send(player, id, buf)}（拒绝落在那里）。
     */
    public static <T extends FabricPacket> void send(class_3222 player, T packet) {
        Objects.requireNonNull(packet, "Packet cannot be null");
        Objects.requireNonNull(packet.getType(), "Packet#getType cannot return null");
        class_2540 buf = new class_2540(io.netty.buffer.Unpooled.buffer());
        packet.write(buf);
        send(player, packet.getType().getId(), buf);
    }

    /**
     * 这条连接属于哪个服务端：{@code handler.field_14140.field_13995}（上游字节码原样）。
     *
     * <p>两个字段在 {@code javap -p} 里都是 public，所以这条不抛，也不需要反射。
     */
    public static MinecraftServer getServer(class_3244 handler) {
        Objects.requireNonNull(handler, "Network handler cannot be null");
        return handler.field_14140.field_13995;
    }

    /** 唯一的拒绝出口：记一行台账 + 抛出给调用点，消息里点名缺哪块能力。 */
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

    /** 上游 {@code ServerPlayNetworking.PlayChannelHandler}：按通道标识符收包（模组实现）。 */
    public interface PlayChannelHandler {

        void receive(MinecraftServer server, class_3222 player, class_3244 handler, class_2540 buf,
                PacketSender sender);
    }

    /** 上游 {@code ServerPlayNetworking.PlayPacketHandler}：按包类型收包（模组实现）。 */
    public interface PlayPacketHandler<T extends FabricPacket> {

        void receive(T packet, class_3222 player, PacketSender sender);
    }
}
