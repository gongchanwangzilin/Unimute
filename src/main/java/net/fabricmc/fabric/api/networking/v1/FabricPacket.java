package net.fabricmc.fabric.api.networking.v1;

import net.minecraft.class_2540;

/**
 * 上游 {@code fabric-networking-api-v1 1.3.11+1802ada577}（Minecraft 1.20.1）的 {@code FabricPacket}。
 *
 * <p><b>依据</b>：{@code fabric-networking-api-v1-1.3.11+1802ada577.jar} 的 {@code javap -p -s}：
 * 两个抽象成员，没有默认方法、没有字段。
 *
 * <p><b>为什么这个类必须存在</b>：{@link PacketSender} 的三条 {@code <T extends FabricPacket>} 重载
 * 把它的名字写在描述符里（{@code Lnet/fabricmc/fabric/api/networking/v1/FabricPacket;}），
 * 缺它 {@code PacketSender} 连签名都声明不出来，模组那条 {@code sendPacket(FabricPacket)} 的
 * {@code methodref} 也链接不过。
 *
 * <p><b>对齐情况</b>：两个成员全部实现（都是抽象声明，由模组自己的记录类实现），无未实现成员。
 * 这个接口本身不需要我们再作答任何东西——序列化与类型标识都由模组写。
 */
public interface FabricPacket {

    /** 把本包写进缓冲区。上游 {@code abstract}。 */
    void write(class_2540 buf);

    /** 本包的类型标识。上游 {@code abstract}；返回值带着通道标识符，{@link PacketSender} 用它选通道。 */
    PacketType<?> getType();
}
