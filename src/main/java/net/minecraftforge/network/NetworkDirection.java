package net.minecraftforge.network;

import net.minecraftforge.fml.LogicalSide;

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
 * <p><b>没声明的成员</b>：{@code getEvent} / {@code buildPacket} / {@code directionFor} —— 它们的形参类型是
 * {@code ICustomPacket} 与 {@code NetworkEvent}（我们还没有这两个类型），声明出来就是链接不到的空壳。
 * 网络层整体未实现，这三条属于「我们没做这件事」，不在这里假装有。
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

    /** 这个方向从哪一侧发出。 */
    public LogicalSide getOriginationSide() {
        return origination;
    }

    /** 这个方向在哪一侧接收。 */
    public LogicalSide getReceptionSide() {
        return reception;
    }
}
