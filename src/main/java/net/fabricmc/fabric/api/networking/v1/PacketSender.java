package net.fabricmc.fabric.api.networking.v1;

import io.netty.util.concurrent.GenericFutureListener;
import io.netty.util.concurrent.Future;
import java.util.Objects;
import net.minecraft.class_2540;
import net.minecraft.class_2596;
import net.minecraft.class_2960;
import net.minecraft.class_7648;

/**
 * 上游 {@code fabric-networking-api-v1 0.92.2}（Minecraft 1.20.1）的 {@code PacketSender}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>十个成员逐字取自该 jar 的 {@code javap -p -s}：三个抽象方法（{@code createPacket}、
 * {@code sendPacket(class_2596)}、{@code sendPacket(class_2596, GenericFutureListener)}、
 * {@code sendPacket(class_2596, class_7648)}——两者是重载不是重复）加六个默认方法。
 * 默认方法的实现按上游字节码重写，没有复制源码文本：
 *
 * <ul>
 *   <li>三处 {@code FabricPacket} 重载：取一个新缓冲区、把包体写进去、用 {@code getType().getId()}
 *       当通道，再交给对应的抽象方法或按通道重载；</li>
 *   <li>三处按通道重载：先按上游同样的两条消息校验非空（{@code "Channel cannot be null"}、
 *       {@code "Payload cannot be null"}），再 {@code createPacket} → {@code sendPacket}。</li>
 * </ul>
 *
 * <h2>行为</h2>
 *
 * <p>这个接口由宿主交给模组（服务端/客户端加入事件里），模组只调{@code sendPacket}这一族。
 * 默认方法<b>不缓存</b>、<b>不重发</b>、<b>不吞异常</b>：一次调用对应一次底层发送。
 * 底层发送失败由 {@code GenericFutureListener} 或 {@code class_7648} 通知，这里不替调用方判成功。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。三处 {@code FabricPacket} 重载里，上游把 {@code payload} 写成局部变量后调用按通道的重载；
 *       我们同样如此——顺序（先 {@code write} 再取 {@code getId}）与字节码一致，因为
 *       {@code getType()} 有实现方自由，调换顺序会改变实现方观察到的调用次序。</li>
 * </ul>
 */
public interface PacketSender {

    /** 把一个缓冲区按通道封成数据包；封装细节由宿主决定，模组只提供内容。 */
    class_2596<?> createPacket(class_2960 channel, class_2540 payload);

    /** 发送一个已经封好的包。 */
    void sendPacket(class_2596<?> packet);

    /**
     * 把 {@code FabricPacket} 写成数据包并发送。
     *
     * @param packet 包体，非空
     * @param <T> 包体类型
     */
    default <T extends FabricPacket> void sendPacket(T packet) {
        class_2540 payload = PacketByteBufs.create();
        packet.write(payload);
        sendPacket(packet.getType().getId(), payload);
    }

    /** 发送一个已经封好的包，并在发送结果上挂监听器。 */
    void sendPacket(class_2596<?> packet, GenericFutureListener<? extends Future<? super Void>> listener);

    /**
     * 把 {@code FabricPacket} 写成数据包并发送，结果交监听器。
     *
     * @param packet 包体，非空
     * @param listener 发送结果监听器
     * @param <T> 包体类型
     */
    default <T extends FabricPacket> void sendPacket(
            T packet, GenericFutureListener<? extends Future<? super Void>> listener) {
        class_2540 payload = PacketByteBufs.create();
        packet.write(payload);
        sendPacket(packet.getType().getId(), payload, listener);
    }

    /** 发送一个已经封好的包，并在发送结果上挂回调。 */
    void sendPacket(class_2596<?> packet, class_7648 callback);

    /**
     * 把 {@code FabricPacket} 写成数据包并发送，结果交回调。
     *
     * @param packet 包体，非空
     * @param callback 发送结果回调
     * @param <T> 包体类型
     */
    default <T extends FabricPacket> void sendPacket(T packet, class_7648 callback) {
        class_2540 payload = PacketByteBufs.create();
        packet.write(payload);
        sendPacket(packet.getType().getId(), payload, callback);
    }

    /**
     * 按通道发送一个缓冲区。
     *
     * @param channel 通道标识，非空
     * @param payload 内容，非空
     */
    default void sendPacket(class_2960 channel, class_2540 payload) {
        Objects.requireNonNull(channel, "Channel cannot be null");
        Objects.requireNonNull(payload, "Payload cannot be null");
        sendPacket(createPacket(channel, payload));
    }

    /**
     * 按通道发送一个缓冲区，结果交监听器。
     *
     * @param channel 通道标识，非空
     * @param payload 内容，非空
     * @param listener 发送结果监听器
     */
    default void sendPacket(
            class_2960 channel,
            class_2540 payload,
            GenericFutureListener<? extends Future<? super Void>> listener) {
        Objects.requireNonNull(channel, "Channel cannot be null");
        Objects.requireNonNull(payload, "Payload cannot be null");
        sendPacket(createPacket(channel, payload), listener);
    }

    /**
     * 按通道发送一个缓冲区，结果交回调。
     *
     * @param channel 通道标识，非空
     * @param payload 内容，非空
     * @param callback 发送结果回调
     */
    default void sendPacket(class_2960 channel, class_2540 payload, class_7648 callback) {
        Objects.requireNonNull(channel, "Channel cannot be null");
        Objects.requireNonNull(payload, "Payload cannot be null");
        sendPacket(createPacket(channel, payload), callback);
    }
}
