package net.fabricmc.fabric.api.networking.v1;

import java.util.function.Function;
import net.minecraft.class_2540;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code PacketType}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}，两个私有字段（{@code id}、{@code constructor}）、
 * 一个私有构造器、{@code static create}、{@code getId}、{@code read}。
 *
 * <h2>对齐情况</h2>
 *
 * <p><b>三个成员全部按字节实现，无未实现成员</b>：
 *
 * <ul>
 *   <li>{@code create(Identifier, Function)}——上游字节码就是 {@code new PacketType<>(id, ctor)}，
 *       <b>不登记、不查重</b>。我们照做：把这里写成「查一张通道注册表」会与上游行为不同，
 *       那条注册在 1.20.1 由 {@code PacketTypeImpl} 承担，不是这条静态方法。</li>
 *   <li>{@code getId}——返回构造时给的标识符。</li>
 *   <li>{@code read(PacketByteBuf)}——调 {@code constructor.apply(buf)}；
 *       {@code constructor} 抛 {@code RuntimeException} 时包成
 *       {@code RuntimeException("Error while handling packet \"%s\": %s", id, 原消息)}，连消息模板照抄，
 *       因为模组与日志解析都按那段文本认「这是解包失败」。</li>
 * </ul>
 *
 * <p><b>它不负责派发</b>：收到包之后由谁调 {@code read}、调完交给哪个监听器，是宿主网络层的事；
 * 本类只是「标识符 + 反序列化函数」这一对数据的载体，上游同形。
 */
public final class PacketType<T extends FabricPacket> {

    private final class_2960 id;
    private final Function<class_2540, T> constructor;

    private PacketType(class_2960 id, Function<class_2540, T> constructor) {
        this.id = id;
        this.constructor = constructor;
    }

    /** 造一个包类型（上游字节码原样：只 new，不登记）。 */
    public static <P extends FabricPacket> PacketType<P> create(class_2960 id,
            Function<class_2540, P> constructor) {
        return new PacketType<>(id, constructor);
    }

    /** 通道标识符。 */
    public class_2960 getId() {
        return id;
    }

    /** 按本类型的反序列化函数读一个包；函数抛出时按上游的消息模板包成 {@code RuntimeException}。 */
    public T read(class_2540 buf) {
        try {
            return constructor.apply(buf);
        } catch (RuntimeException thrown) {
            throw new RuntimeException(
                    "Error while handling packet \"%s\": %s".formatted(id, thrown.getMessage()), thrown);
        }
    }
}
