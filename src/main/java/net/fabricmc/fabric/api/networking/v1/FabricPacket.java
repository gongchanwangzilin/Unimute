package net.fabricmc.fabric.api.networking.v1;

import net.minecraft.class_2540;

/**
 * 上游 {@code fabric-networking-api-v1 0.92.2}（Minecraft 1.20.1）的 {@code FabricPacket}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>成员逐字取自该 jar 的 {@code javap -p -s}：两个抽象方法，无默认实现、无常量、无嵌套类型。
 * 泛型形参名与上界（{@code T extends FabricPacket}）只出现在 {@link PacketType} 与 {@link PacketSender}
 * 的签名里，本接口自己不带类型参数——上游同样如此。
 *
 * <h2>行为</h2>
 *
 * <p>纯契约：序列化由实现方写进 {@code class_2540}，类型标识由实现方在 {@code getType()} 里给出。
 * 我们这一侧只在使用它（{@link PacketSender} 的默认方法、{@link PacketType#read}），不替实现方决定。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。签名与上游一致，不依赖上游补丁、不依赖上游内部类。</li>
 * </ul>
 */
public interface FabricPacket {

    /**
     * 把本包体写进给定缓冲区。
     *
     * @param payload 目标缓冲区，由调用方创建并负责释放
     */
    void write(class_2540 payload);

    /** 本包体的类型（标识 + 反序列化器）。 */
    PacketType<?> getType();
}
