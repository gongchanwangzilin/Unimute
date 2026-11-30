package net.minecraftforge.network;

import net.minecraft.class_2540;
import net.minecraft.class_2596;
import net.minecraft.class_2960;

/**
 * 自定义包的通用接口（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.network.ICustomPacket}）。
 *
 * <p>它是模组「自己的包就是原版 {@code CustomPayloadPacket} 的子类」这条老路的声明面：
 * 模组实现它、我们的 {@code NetworkHooks.onCustomPayload} 消费它。实现者只写两个 getter，
 * 其余走 {@code default}——所以这些 default 的语义必须与上游一致，不能「为了能加载」随便给。
 *
 * <p><b>已实现</b>：{@code getThis()}（上游就是 {@code (T) this}）。
 * <b>未实现</b>：{@code getDirection()}——上游靠 {@code instanceof ClientboundCustomPayloadPacket}
 * 判方向，而那两个原版包的 intermediary 名我们还没在索引里核过，硬写一个猜测的类名会让判定恒假、
 * 于是每个包都被当成「发往服务端」。宁可在被调用时抛带码的异常，也不返回一个恒定的错误方向：
 * 恒定错方向不报错、只走错分支，比崩掉难查得多。
 */
public interface ICustomPacket<T extends class_2596> {

    /** 包体（原版包里的那个 buffer）。 */
    class_2540 getInternalData();

    /** 通道名。 */
    class_2960 getName();

    /** 登录阶段的包序号；非登录包是 {@code -1}。 */
    int getIndex();

    /**
     * 这个包的方向。
     *
     * <p>未实现：见类注释。上游的打法要认两个原版包类型，我们先不带猜测。
     */
    default NetworkDirection getDirection() {
        throw new UnsupportedOperationException(
                "NETWORK_DIRECTION_UNSUPPORTED: ICustomPacket.getDirection() 需要按原版包类型判方向，"
                        + "我们还没有把两个 CustomPayloadPacket 的 intermediary 名核进索引；"
                        + "返回一个恒定方向比抛更糟（模组会按错方向分支）");
    }

    /** 上游的 {@code (T) this}：把这个接口当泛型包用。 */
    @SuppressWarnings("unchecked")
    default T getThis() {
        return (T) this;
    }
}
