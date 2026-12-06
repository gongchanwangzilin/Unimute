package net.fabricmc.fabric.api.networking.v1;

import java.util.Objects;
import java.util.function.Function;
import net.minecraft.class_2540;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-networking-api-v1 0.92.2}（Minecraft 1.20.1）的 {@code PacketType}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>公开面逐字取自 {@code javap -p -s}：{@code create(class_2960, Function) -> PacketType<P>}、
 * {@code getId() -> class_2960}、{@code read(class_2540) -> T}（擦除后返回 {@code FabricPacket}）。
 * 两个私有字段（{@code id}、{@code constructor}）与私有构造器同样是上游形态。
 *
 * <h2>行为</h2>
 *
 * <p>把「id + 反序列化函数」绑成一个不可变值对象；{@link #read} 就是调用那个函数。
 * 上游没有在这里做注册表、缓存或去重，我们也不做——多一个隐藏表会让 {@code getId()} 之外多一条状态，
 * 而模组只会按 {@code getId()} 比较。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。两个入参都做非空校验，失败时抛 {@link NullPointerException} 并点名参数——
 *       上游的构造器里没有校验，但一个 {@code null} id 在任何使用点都会炸，早炸的那一处更靠近写错的地方。</li>
 * </ul>
 *
 * @param <T> 包体类型
 */
public final class PacketType<T extends FabricPacket> {

    private final class_2960 id;
    private final Function<class_2540, T> reader;

    private PacketType(class_2960 id, Function<class_2540, T> reader) {
        this.id = Objects.requireNonNull(id, "id");
        this.reader = Objects.requireNonNull(reader, "reader");
    }

    /** 用一个标识与一个反序列化函数建类型。 */
    public static <P extends FabricPacket> PacketType<P> create(class_2960 id, Function<class_2540, P> reader) {
        return new PacketType<>(id, reader);
    }

    /** 这个类型在通道上的标识。 */
    public class_2960 getId() {
        return id;
    }

    /** 从缓冲区读出一个包体；语义完全由创建时给的函数决定。 */
    public T read(class_2540 payload) {
        return reader.apply(payload);
    }
}
