package net.fabricmc.fabric.api.networking.v1;

import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.local.LocalChannel;
import io.netty.channel.local.LocalServerChannel;
import io.netty.util.concurrent.Future;
import io.netty.util.concurrent.GenericFutureListener;
import java.util.Objects;
import net.minecraft.class_2540;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code FutureListeners}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、三个静态方法，全部实现、无抛：
 *
 * <ul>
 *   <li>{@link #free(class_2540)}——先 {@code requireNonNull(buf, "PacketByteBuf cannot be null")}（上游原文），
 *       返回的监听器在发送完成时释放这个缓冲。缓冲是引用计数的，忘记释放就是内存泄漏；
 *       这条正是给「发完就放手」用的。</li>
 *   <li>{@link #isLocalChannel(Channel)}——{@code LocalServerChannel} 或 {@code LocalChannel} 即本地连接
 *       （上游 {@code instanceof} 两条，顺序照抄）。单机世界的「服务端」就是本地通道，
 *       模组用它判断要不要走网络协议。</li>
 *   <li>{@link #union(GenericFutureListener, GenericFutureListener)}——两个都为 {@code null} 时返回空监听器、
 *       只有一个时直接返回它、两个都有时按 <b>先 A 后 B</b> 的顺序依次调用（上游字节码原样）。
 *       顺序有后果：先释放缓冲再触发依赖它的回调，反过来会读到已释放的缓冲。</li>
 * </ul>
 */
public final class FutureListeners {

    private FutureListeners() {
    }

    /** 发送完成后释放这个缓冲。 */
    public static ChannelFutureListener free(class_2540 buf) {
        Objects.requireNonNull(buf, "PacketByteBuf cannot be null");
        return future -> buf.release();
    }

    /** 是不是本地通道（单机世界的内部连接）。 */
    public static boolean isLocalChannel(Channel channel) {
        return channel instanceof LocalServerChannel || channel instanceof LocalChannel;
    }

    /** 合并两个监听器：都为 null 给空监听器，否则按 A、B 顺序调用。 */
    @SuppressWarnings("unchecked")
    public static <A extends Future<? super Void>, B extends Future<? super Void>>
            GenericFutureListener<? extends Future<? super Void>> union(
                    GenericFutureListener<A> listener, GenericFutureListener<B> listener2) {
        if (listener == null && listener2 == null) {
            return future -> {
            };
        }
        if (listener == null) {
            return listener2;
        }
        if (listener2 == null) {
            return listener;
        }
        GenericFutureListener<Future<? super Void>> first =
                (GenericFutureListener<Future<? super Void>>) (GenericFutureListener<?>) listener;
        GenericFutureListener<Future<? super Void>> second =
                (GenericFutureListener<Future<? super Void>>) (GenericFutureListener<?>) listener2;
        return future -> {
            first.operationComplete(future);
            second.operationComplete(future);
        };
    }
}
