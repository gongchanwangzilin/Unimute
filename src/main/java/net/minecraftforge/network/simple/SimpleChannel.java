package net.minecraftforge.network.simple;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.class_2535;
import net.minecraft.class_2540;
import net.minecraft.class_2596;
import net.minecraft.class_2960;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.PacketDistributor;

/**
 * 一条命名通道（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.network.simple.SimpleChannel}，
 * 逐条按 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p} 原文对齐）。
 *
 * <p>它在模组生命里的位置：{@code <clinit>} 里由 {@code NetworkRegistry.newSimpleChannel(...)} 造出来，
 * {@code FMLCommonSetupEvent} 里一串 {@code registerMessage(...)}，运行期 {@code sendToServer(...)} /
 * {@code send(PacketDistributor.PLAYER.with(...), msg)}。
 *
 * <h2>已实现</h2>
 * <ul>
 *   <li>{@link #registerMessage} 的两档（5 参与 6 参）：真的把编号、类型、编解码器记进表里，
 *       <b>编号或类型重复立刻拒绝</b>。上游对重复编号也是抛（{@code IllegalArgumentException}），
 *       而这类错误在模组侧只表现为「某条消息永远收不到」；</li>
 *   <li>{@link #messageBuilder} 的两档与 {@link MessageBuilder} 的链式方法；</li>
 *   <li>{@link #channelName()} / {@link #protocolVersion()} 这类自报（我们的诊断与注册台账读它）。</li>
 * </ul>
 *
 * <h2>未实现：发送与编码</h2>
 * <p>{@code sendToServer} / {@code send} / {@code sendTo} / {@code reply} / {@code toVanillaPacket} /
 * {@code encodeMessage} / {@code isRemotePresent} 全部<b>抛带码异常</b>，码是
 * {@code NETWORK_TRANSPORT_UNSUPPORTED}。
 *
 * <p>为什么不「记一条日志然后丢掉」：丢了之后模组看起来一切正常，玩家遇到的是「某个功能没反应」，
 * 而日志里那一行在玩家看来是加载器在正常工作。<b>静默少做是最坏的一种</b>。
 * 为什么不回假值：{@code isRemotePresent} 回 {@code false} 会让模组以为对端没装而跳过自己的流程，
 * 同样是不报错地改变行为。
 *
 * <p>这一档的处置口径与项目既定一致：能力缺口 = 我们的债，被调用时立刻可见（带码抛出），
 * 而不是把债藏进一条没人读的日志。
 */
public class SimpleChannel {

    private final class_2960 channelName;

    private final Supplier<String> protocolVersion;

    private final Predicate<String> clientAcceptedVersions;

    private final Predicate<String> serverAcceptedVersions;

    /** 编号 → 处理器。上游用 fastutil 的两个数组表，语义相同。 */
    private final Map<Integer, IndexedMessageCodec.MessageHandler<?>> byIndex = new ConcurrentHashMap<>();

    /** 消息类型 → 编号：用来挡「同一个类型登记两次」。 */
    private final Map<Class<?>, Integer> indexByType = new ConcurrentHashMap<>();

    public SimpleChannel(
            class_2960 channelName,
            Supplier<String> protocolVersion,
            Predicate<String> clientAcceptedVersions,
            Predicate<String> serverAcceptedVersions) {
        this.channelName = Objects.requireNonNull(channelName, "通道名");
        this.protocolVersion = Objects.requireNonNull(protocolVersion, "版本供应者");
        this.clientAcceptedVersions = Objects.requireNonNull(clientAcceptedVersions, "客户端接受判据");
        this.serverAcceptedVersions = Objects.requireNonNull(serverAcceptedVersions, "服务端接受判据");
    }

    /** 通道名（我们的诊断与注册台账读它；上游没有这个方法，加它不改变模组看到的面）。 */
    public class_2960 channelName() {
        return channelName;
    }

    /** 本端声明的协议版本。 */
    public String protocolVersion() {
        return protocolVersion.get();
    }

    /** 客户端能接受的对端版本吗（上游用它做握手判定，我们先把判据留着，握手还没接）。 */
    public boolean clientAccepts(String remoteVersion) {
        return clientAcceptedVersions.test(remoteVersion);
    }

    /** 服务端能接受的对端版本吗。 */
    public boolean serverAccepts(String remoteVersion) {
        return serverAcceptedVersions.test(remoteVersion);
    }

    /** 上游的 5 参档：没有方向要求。 */
    public <MSG> IndexedMessageCodec.MessageHandler<MSG> registerMessage(
            int id,
            Class<MSG> messageType,
            BiConsumer<MSG, class_2540> encoder,
            Function<class_2540, MSG> decoder,
            BiConsumer<MSG, Supplier<NetworkEvent.Context>> messageConsumer) {
        return registerMessage(id, messageType, encoder, decoder, messageConsumer, Optional.empty());
    }

    /** 上游的 6 参档：多一个「这条消息允许的方向」。 */
    public <MSG> IndexedMessageCodec.MessageHandler<MSG> registerMessage(
            int id,
            Class<MSG> messageType,
            BiConsumer<MSG, class_2540> encoder,
            Function<class_2540, MSG> decoder,
            BiConsumer<MSG, Supplier<NetworkEvent.Context>> messageConsumer,
            Optional<NetworkDirection> networkDirection) {
        Objects.requireNonNull(messageType, "消息类型");
        Objects.requireNonNull(encoder, "编码器");
        Objects.requireNonNull(decoder, "解码器");
        Objects.requireNonNull(messageConsumer, "处理器");
        Objects.requireNonNull(networkDirection, "方向（上游用 Optional.empty() 表示不限）");
        if (id < 0) {
            throw new IllegalArgumentException("NETWORK_MESSAGE_INDEX_INVALID: 通道 " + channelName
                    + " 的消息编号不能为负（上游同样拒）：" + id);
        }
        IndexedMessageCodec.MessageHandler<MSG> handler =
                new IndexedMessageCodec.MessageHandler<>(id, messageType, encoder, decoder);
        IndexedMessageCodec.MessageHandler<?> sameIndex = byIndex.putIfAbsent(id, handler);
        if (sameIndex != null) {
            throw new IllegalArgumentException("NETWORK_MESSAGE_INDEX_DUPLICATE: 通道 " + channelName
                    + " 的编号 " + id + " 已经被 " + sameIndex.getMessageType().getName()
                    + " 占用，再登记 " + messageType.getName() + " 会让其中一条永远收不到");
        }
        Integer sameType = indexByType.putIfAbsent(messageType, id);
        if (sameType != null) {
            byIndex.remove(id, handler);
            throw new IllegalArgumentException("NETWORK_MESSAGE_TYPE_DUPLICATE: 通道 " + channelName
                    + " 的消息类型 " + messageType.getName() + " 已经用编号 " + sameType
                    + " 登记过，重复登记会让两条编号指向同一个类型");
        }
        return handler;
    }

    /** 已登记的编号（诊断用；模组看不到这一面）。 */
    public Set<Integer> registeredIndexes() {
        return Set.copyOf(byIndex.keySet());
    }

    /**
     * 编码一条消息（上游：编号 + 负载写进 buffer）。
     *
     * <p>未实现：写 buffer 用的是 {@code FriendlyByteBuf} 的一组写入方法（{@code writeVarInt} 等），
     * 那些成员的 intermediary 名我们还没逐个核过；凭猜测写一个名字，结果是运行期
     * {@code NoSuchMethodError} 指着 buffer 而不是指着我们。等发送面真正接上时一起核。
     */
    public <MSG> int encodeMessage(MSG message, class_2540 buffer) {
        throw new UnsupportedOperationException("NETWORK_TRANSPORT_UNSUPPORTED: 通道 " + channelName
                + " 还没有字节级编码（要写 FriendlyByteBuf 的那组方法，其 intermediary 名还没核）");
    }

    public <MSG> void sendToServer(MSG message) {
        throw transport("sendToServer", message);
    }

    public <MSG> void sendTo(MSG message, class_2535 connection, NetworkDirection direction) {
        throw transport("sendTo", message);
    }

    public <MSG> void send(PacketDistributor.PacketTarget target, MSG message) {
        throw transport("send", message);
    }

    public <MSG> void reply(MSG message, NetworkEvent.Context context) {
        throw transport("reply", message);
    }

    public <MSG> class_2596 toVanillaPacket(MSG message, NetworkDirection direction) {
        throw transport("toVanillaPacket", message);
    }

    public boolean isRemotePresent(class_2535 connection) {
        throw new UnsupportedOperationException("NETWORK_TRANSPORT_UNSUPPORTED: 通道 " + channelName
                + " 还无法回答「对端装没装这个通道」（没有握手）；返回 false 会让模组以为对端没装而跳过自己的流程");
    }

    /** 上游的消息构造器（链式）：{@code messageBuilder(Type.class, id).encoder(...).decoder(...).consumerMainThread(...).add()}。 */
    public <MSG> MessageBuilder<MSG> messageBuilder(Class<MSG> type, int id) {
        return new MessageBuilder<>(this, type, id, Optional.empty());
    }

    /** 上游的 3 参档：带方向要求。 */
    public <MSG> MessageBuilder<MSG> messageBuilder(Class<MSG> type, int id, NetworkDirection direction) {
        return new MessageBuilder<>(this, type, id, Optional.of(Objects.requireNonNull(direction, "方向")));
    }

    private UnsupportedOperationException transport(String what, Object message) {
        return new UnsupportedOperationException("NETWORK_TRANSPORT_UNSUPPORTED: 通道 " + channelName
                + " 的 " + what + "(…) 需要真实连接，我们还没有网络层（消息类型 "
                + (message == null ? "null" : message.getClass().getName()) + "）。这一条是能力缺口，不是模组的问题");
    }

    /**
     * 链式注册消息（上游的 {@code SimpleChannel.MessageBuilder}）。
     *
     * <p>代号为「先攒参数、{@code add()} 才真的登记」：{@code add()} 之前不动通道的登记表，
     * 这样半截的链式调用（忘了 {@code add()}）不会留下一条指向空编解码器的登记项。
     */
    public static class MessageBuilder<MSG> {

        private final SimpleChannel channel;

        private final Class<MSG> type;

        private final int id;

        private final Optional<NetworkDirection> direction;

        private BiConsumer<MSG, class_2540> encoder;

        private Function<class_2540, MSG> decoder;

        private BiConsumer<MSG, Supplier<NetworkEvent.Context>> consumer;

        MessageBuilder(SimpleChannel channel, Class<MSG> type, int id, Optional<NetworkDirection> direction) {
            this.channel = channel;
            this.type = type;
            this.id = id;
            this.direction = direction;
        }

        public MessageBuilder<MSG> encoder(BiConsumer<MSG, class_2540> value) {
            this.encoder = Objects.requireNonNull(value, "编码器");
            return this;
        }

        public MessageBuilder<MSG> decoder(Function<class_2540, MSG> value) {
            this.decoder = Objects.requireNonNull(value, "解码器");
            return this;
        }

        /** 处理器在主线程跑。上游把「主线程」与「网络线程」都归一到同一个处理器，差别只在线程约束。 */
        public MessageBuilder<MSG> consumerMainThread(BiConsumer<MSG, Supplier<NetworkEvent.Context>> value) {
            this.consumer = Objects.requireNonNull(value, "处理器");
            return this;
        }

        /** 处理器在网络线程跑（同上：线程约束还没接，处理器本身是同一份）。 */
        public MessageBuilder<MSG> consumerNetworkThread(BiConsumer<MSG, Supplier<NetworkEvent.Context>> value) {
            this.consumer = Objects.requireNonNull(value, "处理器");
            return this;
        }

        /** 真的登记。缺编解码器或处理器时拒绝——半截的链式调用不该留下一条空登记项。 */
        public void add() {
            if (encoder == null || decoder == null || consumer == null) {
                throw new IllegalStateException("NETWORK_BUILDER_INCOMPLETE: 消息 " + type.getName() + "（编号 " + id
                        + "）的链式注册少了 encoder/decoder/consumer 中的一段；add() 前必须都设好");
            }
            channel.registerMessage(id, type, encoder, decoder, consumer, direction);
        }
    }
}
