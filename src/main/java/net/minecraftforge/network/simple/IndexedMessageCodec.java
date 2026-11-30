package net.minecraftforge.network.simple;

import java.util.function.BiConsumer;
import java.util.function.Function;
import net.minecraft.class_2540;

/**
 * 一条通道上的「编号 → 消息类型」编解码表（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.network.simple.IndexedMessageCodec}）。
 *
 * <p>模组的字节码只引用两样东西：{@code registerMessage(...)} 的返回值类型
 * （{@code IndexedMessageCodec$MessageHandler}）与本类名本身。返回值通常被丢掉，
 * 但**类型必须存在**：模组若写 {@code var h = channel.registerMessage(...)}，缺类就是链接期失败。
 *
 * <p><b>已实现</b>：{@link MessageHandler} 的构造与四个只读属性（编号、类型、编码器、解码器）。
 * <b>未实现</b>：字节级编解码与派发（{@code build} / {@code consume} / {@code findIndex}）——
 * 它们要真的有一条连接，而那正是我们还没有的东西（见 {@code SimpleChannel} 的发送面注释）。
 * 这里不声明那些方法，而不是声明成空壳：声明了就会有模组真的调到它。
 */
public final class IndexedMessageCodec {

    private IndexedMessageCodec() {}

    /**
     * 一条已登记的消息。上游是包内可见的；我们声明成 {@code public}——返回值类型是公开 API 的一部分，
     * 包内可见会让「模组把它赋给一个可推断的变量」在链接期变成 {@code IllegalAccessError}。
     */
    public static final class MessageHandler<MSG> {

        private final int index;

        private final Class<MSG> messageType;

        private final BiConsumer<MSG, class_2540> encoder;

        private final Function<class_2540, MSG> decoder;

        public MessageHandler(
                int index,
                Class<MSG> messageType,
                BiConsumer<MSG, class_2540> encoder,
                Function<class_2540, MSG> decoder) {
            this.index = index;
            this.messageType = messageType;
            this.encoder = encoder;
            this.decoder = decoder;
        }

        /** 这个处理器登记的编号。 */
        public int getIndex() {
            return index;
        }

        /** 这个消息的类型。 */
        public Class<MSG> getMessageType() {
            return messageType;
        }

        /** 编码器（上游可为空，我们的 {@code registerMessage} 要求非空）。 */
        public BiConsumer<MSG, class_2540> getEncoder() {
            return encoder;
        }

        /** 解码器（同上）。 */
        public Function<class_2540, MSG> getDecoder() {
            return decoder;
        }
    }
}
