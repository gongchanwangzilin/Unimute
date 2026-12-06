package net.fabricmc.fabric.api.networking.v1;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.Objects;
import net.minecraft.class_2540;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code PacketByteBufs}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、一个静态常量 {@code EMPTY_PACKET_BYTE_BUF}、
 * 十三个静态工厂。
 *
 * <h2>对齐情况：十三个成员全部实现，无抛</h2>
 *
 * <p>每个都是「校验参数 + 包一层 {@code PacketByteBuf}」，逐条照上游字节码：
 *
 * <ul>
 *   <li>{@code empty()}——返回静态常量 {@code EMPTY_PACKET_BYTE_BUF}，它就是
 *       {@code new PacketByteBuf(Unpooled.EMPTY_BUFFER)}（上游 {@code <clinit>} 原样）。
 *       <b>每次返回同一个实例</b>：上游如此，改成一个新实例会让「空缓冲」多出一份可变状态。</li>
 *   <li>{@code create()}——{@code new PacketByteBuf(Unpooled.buffer())}。</li>
 *   <li>{@code readBytes/readSlice/readRetainedSlice(ByteBuf, int)}——先
 *       {@code requireNonNull(buf, "ByteBuf cannot be null")}（上游原文），再包
 *       {@code readBytes(int)} / {@code readSlice(int)} / {@code readRetainedSlice(int)}。
 *       <b>三个是不同的方法</b>：slice 共享底层内存、retainedSlice 还要多一次引用计数，
 *       写成同一个会让模组的释放次数错。</li>
 *   <li>{@code copy/slice/retainedSlice/duplicate/retainedDuplicate} 的无参与带区间两种形态——
 *       同样先 {@code requireNonNull}，再调 netty 上同名方法包一层。</li>
 * </ul>
 *
 * <p>不吞异常、不做补偿：参数为 null 时按上游抛 {@code NullPointerException}，消息文本照抄。
 */
public final class PacketByteBufs {

    /** 空缓冲常量（上游 {@code EMPTY_PACKET_BYTE_BUF}：{@code Unpooled.EMPTY_BUFFER} 的包装）。 */
    private static final class_2540 EMPTY_PACKET_BYTE_BUF = new class_2540(Unpooled.EMPTY_BUFFER);

    private PacketByteBufs() {
    }

    /** 共享的空缓冲（上游返回同一个实例）。 */
    public static class_2540 empty() {
        return EMPTY_PACKET_BYTE_BUF;
    }

    /** 一个新的、可写的缓冲。 */
    public static class_2540 create() {
        return new class_2540(Unpooled.buffer());
    }

    /** 从 {@code buf} 读走 {@code length} 字节并包成新的缓冲（上游字节码原样）。 */
    public static class_2540 readBytes(ByteBuf buf, int length) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.readBytes(length));
    }

    /** 从 {@code buf} 读一个共享底层内存的切片（上游字节码原样）。 */
    public static class_2540 readSlice(ByteBuf buf, int length) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.readSlice(length));
    }

    /** 从 {@code buf} 读一个保留引用计数的切片（上游字节码原样）。 */
    public static class_2540 readRetainedSlice(ByteBuf buf, int length) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.readRetainedSlice(length));
    }

    /** 深拷贝整个缓冲（上游字节码原样）。 */
    public static class_2540 copy(ByteBuf buf) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.copy());
    }

    /** 深拷贝区间（上游字节码原样）。 */
    public static class_2540 copy(ByteBuf buf, int index, int length) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.copy(index, length));
    }

    /** 共享底层内存的切片（上游字节码原样）。 */
    public static class_2540 slice(ByteBuf buf) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.slice());
    }

    /** 保留引用计数的切片（上游字节码原样）。 */
    public static class_2540 retainedSlice(ByteBuf buf) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.retainedSlice());
    }

    /** 共享底层内存的区间切片（上游字节码原样）。 */
    public static class_2540 slice(ByteBuf buf, int index, int length) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.slice(index, length));
    }

    /** 保留引用计数的区间切片（上游字节码原样）。 */
    public static class_2540 retainedSlice(ByteBuf buf, int index, int length) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.retainedSlice(index, length));
    }

    /** 共享底层内存、独立读写位的副本视图（上游字节码原样）。 */
    public static class_2540 duplicate(ByteBuf buf) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.duplicate());
    }

    /** 保留引用计数的副本视图（上游字节码原样）。 */
    public static class_2540 retainedDuplicate(ByteBuf buf) {
        Objects.requireNonNull(buf, "ByteBuf cannot be null");
        return new class_2540(buf.retainedDuplicate());
    }
}
