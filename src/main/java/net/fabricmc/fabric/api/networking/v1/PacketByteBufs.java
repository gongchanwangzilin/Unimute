package net.fabricmc.fabric.api.networking.v1;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.Objects;
import net.minecraft.class_2540;

/**
 * 上游 {@code fabric-networking-api-v1 0.92.2}（Minecraft 1.20.1）的 {@code PacketByteBufs}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>公开面逐字取自 {@code javap -p -s}：十三个静态工厂，全部返回 {@code class_2540}。
 * 上游的形态是「不做任何自己的逻辑，只是把 {@link ByteBuf} 的某个视图包成 {@code class_2540}」，
 * {@code class_2540} 只有一个 {@code (ByteBuf)} 构造器（已用 {@code javap} 核实），所以每个工厂都是一行。
 *
 * <h2>行为</h2>
 *
 * <p>{@link #empty()} 返回同一个只读空缓冲区实例（上游是静态常量，我们同样是）；
 * {@link #create()} 返回一个新的可写缓冲区。其余方法把 {@link ByteBuf} 的对应操作结果包起来——
 * 引用计数语义<b>跟着那个视图走</b>：{@code slice}/{@code retainedSlice}/{@code duplicate} 的差别与
 * 上游一致，在这里替调用方 retain 或 release 都会让模组的引用计数算错。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。</li>
 * </ul>
 */
public final class PacketByteBufs {

    private static final class_2540 EMPTY = new class_2540(Unpooled.EMPTY_BUFFER);

    private PacketByteBufs() {
    }

    /** 只读空缓冲区。 */
    public static class_2540 empty() {
        return EMPTY;
    }

    /** 新的可写缓冲区。 */
    public static class_2540 create() {
        return new class_2540(Unpooled.buffer());
    }

    /** 读走 {@code length} 字节并包成缓冲区。 */
    public static class_2540 readBytes(ByteBuf source, int length) {
        return new class_2540(Objects.requireNonNull(source, "source").readBytes(length));
    }

    /** 读走 {@code length} 字节的切片视图。 */
    public static class_2540 readSlice(ByteBuf source, int length) {
        return new class_2540(Objects.requireNonNull(source, "source").readSlice(length));
    }

    /** 读走 {@code length} 字节的保留切片视图。 */
    public static class_2540 readRetainedSlice(ByteBuf source, int length) {
        return new class_2540(Objects.requireNonNull(source, "source").readRetainedSlice(length));
    }

    /** 整个缓冲区的副本。 */
    public static class_2540 copy(ByteBuf source) {
        return new class_2540(Objects.requireNonNull(source, "source").copy());
    }

    /** {@code [start, start+length)} 的副本。 */
    public static class_2540 copy(ByteBuf source, int start, int length) {
        return new class_2540(Objects.requireNonNull(source, "source").copy(start, length));
    }

    /** 整个缓冲区的切片视图。 */
    public static class_2540 slice(ByteBuf source) {
        return new class_2540(Objects.requireNonNull(source, "source").slice());
    }

    /** {@code [index, index+length)} 的切片视图。 */
    public static class_2540 slice(ByteBuf source, int index, int length) {
        return new class_2540(Objects.requireNonNull(source, "source").slice(index, length));
    }

    /** 整个缓冲区的保留切片视图。 */
    public static class_2540 retainedSlice(ByteBuf source) {
        return new class_2540(Objects.requireNonNull(source, "source").retainedSlice());
    }

    /** {@code [index, index+length)} 的保留切片视图。 */
    public static class_2540 retainedSlice(ByteBuf source, int index, int length) {
        return new class_2540(Objects.requireNonNull(source, "source").retainedSlice(index, length));
    }

    /** 整个缓冲区的共享内容视图。 */
    public static class_2540 duplicate(ByteBuf source) {
        return new class_2540(Objects.requireNonNull(source, "source").duplicate());
    }

    /** 整个缓冲区的保留共享内容视图。 */
    public static class_2540 retainedDuplicate(ByteBuf source) {
        return new class_2540(Objects.requireNonNull(source, "source").retainedDuplicate());
    }
}
