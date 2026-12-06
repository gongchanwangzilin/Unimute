package net.fabricmc.fabric.impl.networking;

import io.netty.util.concurrent.GenericFutureListener;
import io.netty.util.concurrent.Future;
import java.util.Objects;
import net.minecraft.class_2596;
import net.minecraft.class_7648;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.networking.GenericFutureListenerHolder}。
 *
 * <p><b>为什么需要它</b>：{@code PacketSender#sendPacket(Identifier, PacketByteBuf, GenericFutureListener)}
 * 的上游字节码是 {@code sendPacket(channel, payload, GenericFutureListenerHolder.create(listener))}——
 * 原版的 {@link class_7648}（{@code PacketCallbacks}）是那条重载的唯一入口，而它只认
 * 「{@code PacketCallbacks} 的实例」这一种参数。所以监听器必须先有个载体。
 *
 * <p><b>依据</b>：同一个 jar 的 {@code javap -p -s} 与 {@code javap -p -c}。上游这个类四个成员：
 * 私有构造器、{@code static create}、{@code getDelegate}、{@code method_45083}/{@code method_45086}
 * （{@code class_7648} 的两条默认方法）。逐条照做：
 *
 * <ul>
 *   <li>{@code create(null)} 返回 {@code null}——上游字节码里就是 {@code ifnonnull} 早退，
 *       所以 {@code null} 监听器不会被包成一个「什么都不做」的对象。</li>
 *   <li>{@code method_45083()} 抛 {@code AssertionError("Should not be called")}——上游原样。
 *       这条是原版「发送成功」回调，真正的监听器由网络层通过 {@link #getDelegate()} 取走；
 *       这里如果默默什么都不做，会让「监听器没被挂上」看起来像「挂上了但没触发」。</li>
 *   <li>{@code method_45086()} 返回 {@code null}——上游原样（本类只承载监听器，不承载包）。</li>
 * </ul>
 *
 * <p><b>对齐情况</b>：四个成员全部实现，无未实现成员。这个类在 {@code impl} 包下，模组不引用它，
 * 它只是 {@code PacketSender} 默认方法内部的载体，公开它只为让宿主网络层将来能 {@link #getDelegate()} 取回监听器。
 */
public final class GenericFutureListenerHolder implements class_7648 {

    private final GenericFutureListener<? extends Future<? super Void>> delegate;

    private GenericFutureListenerHolder(GenericFutureListener<? extends Future<? super Void>> delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }

    /** {@code null} 原样返回 {@code null}（上游字节码的早退），否则包一层。 */
    public static GenericFutureListenerHolder create(
            GenericFutureListener<? extends Future<? super Void>> delegate) {
        return delegate == null ? null : new GenericFutureListenerHolder(delegate);
    }

    /** 被包的 netty 监听器。 */
    public GenericFutureListener<? extends Future<? super Void>> getDelegate() {
        return delegate;
    }

    /** 原版「已发送」回调：本类不该走这条（监听器由网络层取走），上游同样抛。 */
    @Override
    public void method_45083() {
        throw new AssertionError("Should not be called");
    }

    /** 本类只承载监听器，不承载包：上游同样返回 {@code null}。 */
    @Override
    public class_2596<?> method_45086() {
        return null;
    }
}
