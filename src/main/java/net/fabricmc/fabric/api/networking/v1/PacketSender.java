package net.fabricmc.fabric.api.networking.v1;

import io.netty.buffer.Unpooled;
import io.netty.util.concurrent.GenericFutureListener;
import io.netty.util.concurrent.Future;
import java.util.Objects;
import net.fabricmc.fabric.impl.networking.GenericFutureListenerHolder;
import net.minecraft.class_2540;
import net.minecraft.class_2596;
import net.minecraft.class_2960;
import net.minecraft.class_7648;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code PacketSender}。
 *
 * <p><b>依据（字节，不是记忆）</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的
 * {@code javap -p -s} 与 {@code javap -p -c}。上游是接口，10 个成员：4 个抽象原语、
 * 3 个 {@code FabricPacket} 默认重载、3 个按通道标识符的默认重载。
 *
 * <h2>对齐情况</h2>
 *
 * <p><b>10 个成员全部实现，无一抛 {@code UnsupportedOperationException}，无一返回假值。</b>
 * 逐条与上游字节对齐：
 *
 * <ul>
 *   <li>{@code createPacket(Identifier, PacketByteBuf)}、{@code sendPacket(Packet)}、
 *       {@code sendPacket(Packet, GenericFutureListener)}、{@code sendPacket(Packet, PacketCallbacks)}
 *       ——上游就是 {@code abstract}，这里同样声明为抽象：<b>实现由宿主交给模组的那个实例负</b>
 *       （上游由 {@code PacketSenderImpl} 提供，那是实现类，不是这条接口的公开面）。声明成默认体等于
 *       替宿主编一个「发送成功」的答案，所以不做。</li>
 *   <li>三个 {@code FabricPacket} 重载——上游字节码是「新建 {@code Unpooled.buffer()} 的
 *       {@code PacketByteBuf} → {@code packet.write(buf)} → 按 {@code packet.getType().getId()} 走通道重载」。
 *       我们逐条照做，没有改成一个「记下待发」的队列。</li>
 *   <li>{@code sendPacket(Identifier, PacketByteBuf)} 与带 {@code PacketCallbacks} 的那条——上游先
 *       {@code requireNonNull(channel, "Channel cannot be null")}、{@code requireNonNull(payload, "Payload cannot be null")}，
 *       再 {@code sendPacket(createPacket(channel, payload))}；连 {@code requireNonNull} 的消息文本都照抄，
 *       因为模组会把那段文本当成判据（上游自己的用例就按它断言）。</li>
 *   <li>{@code sendPacket(Identifier, PacketByteBuf, GenericFutureListener)}——上游把监听器包成
 *       {@link GenericFutureListenerHolder}（{@code null} 原样传 {@code null}）再走
 *       {@code PacketCallbacks} 那条。我们按同一形态实现，见该类的 javadoc。</li>
 * </ul>
 *
 * <h2>谁调用它</h2>
 *
 * <p>只由模组字节码经反射/注入消费（例如 {@code ServerPlayNetworking.PlayChannelHandler#receive} 的形参）。
 * 仓内产品代码直接调用它是缺陷：那等于我们替模组发了一个包。
 */
public interface PacketSender {

    /** 按通道标识符组一个包。上游 {@code abstract}：真正的组包要知道通道注册表，那是宿主实现的事。 */
    class_2596<?> createPacket(class_2960 channel, class_2540 payload);

    /** 发一个已经组好的包。上游 {@code abstract}。 */
    void sendPacket(class_2596<?> packet);

    /** 发一个 {@code FabricPacket}：写进新建的缓冲区，按 {@code getType().getId()} 走通道重载（上游字节码原样）。 */
    default <T extends FabricPacket> void sendPacket(T packet) {
        class_2540 buf = new class_2540(Unpooled.buffer());
        packet.write(buf);
        sendPacket(packet.getType().getId(), buf);
    }

    /** 发一个已经组好的包，并挂一个 netty 监听器。上游 {@code abstract}。 */
    void sendPacket(class_2596<?> packet,
            GenericFutureListener<? extends Future<? super Void>> listener);

    /** 发一个 {@code FabricPacket} 并挂 netty 监听器（上游字节码原样：先写缓冲，再走带监听器的通道重载）。 */
    default <T extends FabricPacket> void sendPacket(T packet,
            GenericFutureListener<? extends Future<? super Void>> listener) {
        class_2540 buf = new class_2540(Unpooled.buffer());
        packet.write(buf);
        sendPacket(packet.getType().getId(), buf, listener);
    }

    /** 发一个已经组好的包，并挂原版的 {@code PacketCallbacks}。上游 {@code abstract}。 */
    void sendPacket(class_2596<?> packet, class_7648 callbacks);

    /** 发一个 {@code FabricPacket} 并挂 {@code PacketCallbacks}（上游字节码原样）。 */
    default <T extends FabricPacket> void sendPacket(T packet, class_7648 callbacks) {
        class_2540 buf = new class_2540(Unpooled.buffer());
        packet.write(buf);
        sendPacket(packet.getType().getId(), buf, callbacks);
    }

    /** 按通道标识符发：先 {@code createPacket} 再 {@code sendPacket}（上游字节码原样，含两条 requireNonNull 的消息文本）。 */
    default void sendPacket(class_2960 channel, class_2540 payload) {
        Objects.requireNonNull(channel, "Channel cannot be null");
        Objects.requireNonNull(payload, "Payload cannot be null");
        sendPacket(createPacket(channel, payload));
    }

    /** 按通道标识符发并挂 netty 监听器：监听器先包成 {@code PacketCallbacks}（上游字节码原样）。 */
    default void sendPacket(class_2960 channel, class_2540 payload,
            GenericFutureListener<? extends Future<? super Void>> listener) {
        sendPacket(channel, payload, GenericFutureListenerHolder.create(listener));
    }

    /** 按通道标识符发并挂 {@code PacketCallbacks}（上游字节码原样）。 */
    default void sendPacket(class_2960 channel, class_2540 payload, class_7648 callbacks) {
        Objects.requireNonNull(channel, "Channel cannot be null");
        Objects.requireNonNull(payload, "Payload cannot be null");
        sendPacket(createPacket(channel, payload), callbacks);
    }
}
