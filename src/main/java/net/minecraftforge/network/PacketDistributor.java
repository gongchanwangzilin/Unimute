package net.minecraftforge.network;

import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.class_1297;
import net.minecraft.class_1937;
import net.minecraft.class_2535;
import net.minecraft.class_2596;
import net.minecraft.class_2818;
import net.minecraft.class_3222;
import net.minecraft.class_5321;

/**
 * 「把这条消息发给谁」（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.network.PacketDistributor}，
 * 逐条按 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p} 原文对齐）。
 *
 * <p>模组的固定写法是 {@code CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg)}：
 * 所以<b>这些静态字段必须是真的实例</b>（{@code GETSTATIC} 取值），{@code with(...)} 必须返回能继续 {@code send} 的目标，
 * {@code TargetPoint.p(...)} 必须返回真的供应者。字段给 null 就是模组 clinit 或发送处当场 NPE。
 *
 * <p><b>已实现</b>：九个静态分发目标、{@code with(Supplier)} / {@code noArg()}、上游的
 * {@code (BiFunction, NetworkDirection)} 构造器（模组自建分发目标走它，描述符逐字对齐）、
 * {@code TargetPoint} 的两个构造与 {@code p(...)}、{@link PacketTarget#getDirection()} 与 {@link PacketTarget#send}。
 *
 * <p><b>{@code send} 的两种结局</b>：模组自建目标带着自己给的 {@code Consumer<Packet<?>>}，照上游调它
 * （真的发得出去）；我们那九个静态目标没有连接层，抛 {@code NETWORK_TRANSPORT_UNSUPPORTED}（带码、带方向与包类型）。
 * 后者是能力缺口，不是模组的问题——写在这里，因为「静默少做」不合法。
 */
public class PacketDistributor<T> {

    public static final PacketDistributor<class_3222> PLAYER =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    public static final PacketDistributor<class_5321> DIMENSION =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    public static final PacketDistributor<TargetPoint> NEAR =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    public static final PacketDistributor<Void> ALL =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    public static final PacketDistributor<Void> SERVER =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_SERVER);

    public static final PacketDistributor<class_1297> TRACKING_ENTITY =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    public static final PacketDistributor<class_1297> TRACKING_ENTITY_AND_SELF =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    public static final PacketDistributor<class_2818> TRACKING_CHUNK =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    public static final PacketDistributor<List<class_2535>> NMLIST =
            new PacketDistributor<>(NetworkDirection.PLAY_TO_CLIENT);

    private final NetworkDirection direction;

    /** 上游的发送函数因子；{@code null} 表示这是我们自己那九个静态目标（没有连接层可发）。 */
    private final BiFunction<PacketDistributor<T>, Supplier<T>, Consumer<class_2596>> functor;

    public PacketDistributor(NetworkDirection direction) {
        this.direction = Objects.requireNonNull(direction, "分发方向");
        this.functor = null;
    }

    /**
     * 上游 {@code PacketDistributor(BiFunction, NetworkDirection)}——模组自建分发目标走这一条
     * （描述符 {@code (Ljava/util/function/BiFunction;Lnet/minecraftforge/network/NetworkDirection;)V}，
     * 逐字取自 {@code javap -p -s}）。
     *
     * <p>语义照上游：{@code functor.apply(this, argument)} 造出「把包交给谁」的 {@code Consumer}，
     * {@link PacketTarget#send} 再调它。所以模组自己的分发目标是<b>真的能发</b>的——它用的是模组自己给的连接路径，
     * 不需要我们有网络层。我们那九个静态目标没有 functor，发送时按能力缺口拒绝（见 {@link PacketTarget#send}）。
     */
    public PacketDistributor(
            BiFunction<PacketDistributor<T>, Supplier<T>, Consumer<class_2596>> functor,
            NetworkDirection direction) {
        this.direction = Objects.requireNonNull(direction, "分发方向");
        this.functor = Objects.requireNonNull(functor, "发送函数因子");
    }

    /** 带一个参数的目标（玩家 / 维度 / 点 / 实体 / 区块 / 连接列表）。 */
    public PacketTarget with(Supplier<T> argument) {
        Objects.requireNonNull(argument, "分发目标的参数供应者");
        return new PacketTarget(direction, channelNameHint(argument),
                this.functor == null ? null : this.functor.apply(this, argument));
    }

    /** 不带参数的目标（广播 / 发给服务端）；上游实现就是 {@code with(() -> null)}。 */
    public PacketTarget noArg() {
        return with(() -> null);
    }

    /**
     * 诊断用的一句话：这个分发目标的参数是什么类型。
     *
     * <p>不向模组承诺任何东西，也不调用参数供应者——供应者可能是 {@code () -> Minecraft.getInstance().player}，
     * 在错误线程上调它会抛。只看类型。
     */
    private static String channelNameHint(Supplier<?> argument) {
        return "supplier@" + Integer.toHexString(System.identityHashCode(argument));
    }

    /**
     * 一次「发给谁」的具体目标。
     *
     * <p>两种来源：模组自建分发目标（{@code PacketDistributor(BiFunction, NetworkDirection)}）带一个真的
     * {@code Consumer<Packet<?>>}，{@code send} 就调它——那是模组自己的连接路径；我们那九个静态目标没有
     * 连接层可用，{@code send} 按能力缺口带码拒绝（{@code NETWORK_TRANSPORT_UNSUPPORTED}）。
     */
    public static final class PacketTarget {

        private final NetworkDirection direction;

        private final String targetDescription;

        /** 上游的 {@code packetConsumer}；{@code null} 表示这是我们的静态目标（没有连接层）。 */
        private final Consumer<class_2596> packetConsumer;

        PacketTarget(NetworkDirection direction, String targetDescription, Consumer<class_2596> packetConsumer) {
            this.direction = direction;
            this.targetDescription = targetDescription;
            this.packetConsumer = packetConsumer;
        }

        /** 这个目标往哪个方向发。 */
        public NetworkDirection getDirection() {
            return direction;
        }

        /**
         * 上游：把已经编好的包交给连接。
         *
         * <p>有 {@code packetConsumer} 时照上游调它；没有时（我们的静态目标）抛
         * {@code NETWORK_TRANSPORT_UNSUPPORTED}——包的类型与方向写进消息里，否则「谁在用这个发送面」
         * 在日志上无从分辨。
         *
         * @throws NullPointerException          包为 null（上游 {@code Consumer} 的判据就在下游，这里提前给同一类异常）
         * @throws UnsupportedOperationException 这个目标没有连接层可发
         */
        public void send(class_2596 packet) {
            Objects.requireNonNull(packet, "packet");
            if (this.packetConsumer != null) {
                this.packetConsumer.accept(packet);
                return;
            }
            throw new UnsupportedOperationException("NETWORK_TRANSPORT_UNSUPPORTED: 分发包 " + targetDescription
                    + "（方向 " + direction + "，包类型 " + packet.getClass().getName()
                    + "）需要真实连接，我们还没有网络层");
        }
    }

    /**
     * 以某个点为中心的球形范围（上游的 {@code PacketDistributor$TargetPoint}）。
     *
     * <p>它的构造与 {@code p(...)} 是<b>被取值</b>的（模组会把 {@code p(...)} 的返回值直接传给 {@code NEAR.with(...)}），
     * 所以坐标与半径都真的存下来——将来接上发送面时，这些值就是判据的输入。
     */
    public static final class TargetPoint {

        private final class_3222 excluded;

        private final double x;

        private final double y;

        private final double z;

        private final double radiusSquared;

        private final class_5321 dimension;

        public TargetPoint(class_3222 excluded, double x, double y, double z, double radiusSquared,
                class_5321 dimension) {
            this.excluded = excluded;
            this.x = x;
            this.y = y;
            this.z = z;
            this.radiusSquared = radiusSquared;
            this.dimension = dimension;
        }

        public TargetPoint(double x, double y, double z, double radiusSquared, class_5321 dimension) {
            this(null, x, y, z, radiusSquared, dimension);
        }

        /** 上游：一个「用这份坐标建目标」的供应者（模组直接把它交给 {@code NEAR.with(...)}）。 */
        public static Supplier<TargetPoint> p(double x, double y, double z, double radiusSquared,
                class_5321 dimension) {
            return () -> new TargetPoint(x, y, z, radiusSquared, dimension);
        }

        /** 被排除的那个玩家（没有就是 {@code null}，上游同样如此）。 */
        public class_3222 excluded() {
            return excluded;
        }

        public double x() {
            return x;
        }

        public double y() {
            return y;
        }

        public double z() {
            return z;
        }

        /** 半径的平方（上游存的就是平方，避免每次比较开方）。 */
        public double radiusSquared() {
            return radiusSquared;
        }

        public class_5321 dimension() {
            return dimension;
        }
    }
}
