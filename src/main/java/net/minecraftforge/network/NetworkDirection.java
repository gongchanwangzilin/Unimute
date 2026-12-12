package net.minecraftforge.network;

import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraftforge.fml.LogicalSide;
import org.apache.commons.lang3.tuple.Pair;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.network.NetworkDirection}。
 *
 * <p><b>四个枚举常量必须是真常量</b>：模组在 `<clinit>` 里就把它们当字段值存起来、当参数传下去
 * （create 的 `AllPackets#<init>` 就是这么拿的）。凭空少一个，模组的类初始化就是 {@code NoSuchFieldError}，
 * 而报错指向模组。
 *
 * <p><b>方向与侧别的对应是语义，不是装饰</b>：{@code PLAY_TO_CLIENT} 的发出侧是服务端、接收侧是客户端，
 * {@code reply()} 给反向的那一个。写成「同侧」会让模组把包发回自己。
 *
 * <p><b>{@code buildPacket} 已声明但按 B 栏拒绝</b>（上游描述符
 * {@code (Lorg/apache/commons/lang3/tuple/Pair;Lnet/minecraft/class_2960;)Lnet/minecraftforge/network/ICustomPacket;}）：
 * 上游在这里 new 原版 {@code ClientboundCustomPayloadPacket} / {@code ServerboundCustomPayloadPacket}，
 * 并靠 <b>Forge 对原版类的补丁</b>让那两个包实现 {@code ICustomPacket}。我们运行期不给原版打补丁，
 * 造不出「既是原版包、又实现 ICustomPacket」的对象；自造一个实现会让模组的 {@code instanceof} 判定与
 * 包类型分派同时走错。所以调用时抛 {@code SHIM_MEMBER_UNIMPLEMENTED}，消息写明缺的是哪一段。
 *
 * <p><b>没声明的成员</b>：{@code getEvent} / {@code directionFor} —— 前者要 {@code NetworkEvent} 的四个子类
 * （我们还没实现），后者要四个原版包类做 {@code instanceof} 分派（同上，缺补丁面）。网络层整体未实现，
 * 这几条属于「我们没做这件事」，不在这里假装有。
 */
public enum NetworkDirection {

    PLAY_TO_SERVER(LogicalSide.CLIENT, LogicalSide.SERVER),
    PLAY_TO_CLIENT(LogicalSide.SERVER, LogicalSide.CLIENT),
    LOGIN_TO_SERVER(LogicalSide.CLIENT, LogicalSide.SERVER),
    LOGIN_TO_CLIENT(LogicalSide.SERVER, LogicalSide.CLIENT);

    private final LogicalSide origination;

    private final LogicalSide reception;

    NetworkDirection(LogicalSide origination, LogicalSide reception) {
        this.origination = origination;
        this.reception = reception;
    }

    /** 反向的那一个：发往客户端的回复发往服务端，反之亦然（登录/游戏两个阶段的对应各自独立）。 */
    public NetworkDirection reply() {
        return switch (this) {
            case PLAY_TO_SERVER -> PLAY_TO_CLIENT;
            case PLAY_TO_CLIENT -> PLAY_TO_SERVER;
            case LOGIN_TO_SERVER -> LOGIN_TO_CLIENT;
            case LOGIN_TO_CLIENT -> LOGIN_TO_SERVER;
        };
    }

    /**
     * 把一个「缓冲 + 包序号 + 通道名」组成一个可发送的包（上游 {@code <T extends Packet<?>> ICustomPacket<T>}）。
     *
     * <p>见类文档：上游的产物是打过补丁的原版包，我们没有补丁面，因此这里带码拒绝。
     *
     * @throws UnsupportedOperationException 总是（{@code SHIM_MEMBER_UNIMPLEMENTED}）
     */
    public <T extends net.minecraft.class_2596> ICustomPacket<T> buildPacket(
            Pair<class_2540, Integer> packet, class_2960 channel) {
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " NetworkDirection." + name() + ".buildPacket(channel=" + channel + ", index="
                        + (packet == null ? "null" : packet.getRight())
                        + ")：上游造的是打过 Forge 补丁的原版 CustomPayloadPacket，我们运行期不给原版打补丁，"
                        + "造不出同时是原版包又实现 ICustomPacket 的对象；这一条是能力缺口，不是模组的问题");
    }

    /** 这个方向从哪一侧发出。 */
    public LogicalSide getOriginationSide() {
        return origination;
    }

    /** 这个方向在哪一侧接收。 */
    public LogicalSide getReceptionSide() {
        return reception;
    }
}
