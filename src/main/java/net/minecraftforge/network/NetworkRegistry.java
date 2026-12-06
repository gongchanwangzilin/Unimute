package net.minecraftforge.network;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.class_2960;
import net.minecraftforge.network.event.EventNetworkChannel;
import net.minecraftforge.network.simple.SimpleChannel;

/**
 * 网络通道的登记处（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.network.NetworkRegistry}，
 * 逐条按 {@code forge-1.20.1-47.4.28-universal.jar} 的 {@code javap -p} 原文对齐）。
 *
 * <p>上游公开面里模组真正用的只有两条：{@code newSimpleChannel(...)}（11 个制品在 {@code <clinit>} 里调）
 * 与 {@code acceptMissingOr(...)}。它们是<b>被取值</b>的，返回值必须是真对象——通道名与版本判定
 * 后面会被 {@code SimpleChannel} 拿去比对，给 null 就是模组 clinit 当场 NPE。
 *
 * <p><b>已实现</b>：通道登记（同名通道重复登记 → 显式拒绝）、版本判定谓词的原样保存、
 * {@code acceptMissingOr} 的两档。
 *
 * <p><b>未实现</b>：握手、{@code gatherLoginPayloads} 那一族（需要真实的登录通道）。它们不在本类的公开面上，
 * 而本类公开面上「发/收」的部分统一在 {@link SimpleChannel} 里带码拒绝——一条明确的「我们还没做」，
 * 好过一条假装成功的发送。
 */
public class NetworkRegistry {

    /**
     * 上游 {@code NetworkRegistry$LoginPayload}：登录期要发的一段通道数据（成员按 {@code javap -p -s} 抄）。
     *
     * <p>它是纯数据载体：包体、通道名、一段给人看的上文、以及「对端必须回应」的标记。上游在登录握手时
     * 把这些攒起来发出去；我们<b>没有登录通道</b>（{@code gatherLoginPayloads} 那一族同样没实现），
     * 所以这个类现在只会由模组自己构造与读取——它的取值语义是真的，发送那一步不在。
     */
    public static class LoginPayload {

        private final net.minecraft.class_2540 data;

        private final class_2960 channelName;

        private final String messageContext;

        private final boolean needsResponse;

        public LoginPayload(net.minecraft.class_2540 data, class_2960 channelName, String messageContext) {
            this(data, channelName, messageContext, true);
        }

        public LoginPayload(net.minecraft.class_2540 data, class_2960 channelName, String messageContext,
                boolean needsResponse) {
            this.data = Objects.requireNonNull(data, "data");
            this.channelName = Objects.requireNonNull(channelName, "channelName");
            this.messageContext = messageContext;
            this.needsResponse = needsResponse;
        }

        public net.minecraft.class_2540 getData() {
            return this.data;
        }

        public class_2960 getChannelName() {
            return this.channelName;
        }

        public String getMessageContext() {
            return this.messageContext;
        }

        public boolean needsResponse() {
            return this.needsResponse;
        }
    }

    /** 上游用于「接受原版」的标记串（模组会拿它的值做版本比较）。 */
    public static final String ACCEPTVANILLA = "ACCEPTVANILLA";

    /** 已登记的通道名（同一进程内，键是通道标识符）。 */
    private static final Map<class_2960, SimpleChannel> CHANNELS = new ConcurrentHashMap<>();

    /** 已登记的事件通道（{@code newEventChannel} 的那一族）。 */
    private static final Map<class_2960, EventNetworkChannel> EVENT_CHANNELS = new ConcurrentHashMap<>();

    public NetworkRegistry() {}

    /** 上游：接受 {@code accepted} 这个版本，或者对端根本没装这个通道。 */
    public static Predicate<String> acceptMissingOr(String accepted) {
        Objects.requireNonNull(accepted, "acceptMissingOr 的版本串");
        return version -> version == null || version.equals(accepted);
    }

    /** 上游：接受 {@code accepted} 判为真的版本，或者对端根本没装这个通道。 */
    public static Predicate<String> acceptMissingOr(Predicate<String> accepted) {
        Objects.requireNonNull(accepted, "acceptMissingOr 的谓词");
        return version -> version == null || accepted.test(version);
    }

    /**
     * 建一条简单通道。
     *
     * <p>同名通道重复登记是**模组冲突**：上游在同一进程里也只有一个实例，第二个登记会被锁拒。
     * 我们给一条能读懂的话并停——不「先到者胜」，也不悄悄返回前一个：两个模组用同一个通道名
     * 说明它们都以为自己在跟对端说话，静默合并会让其中一个的处理器永远不触发。
     */
    public static SimpleChannel newSimpleChannel(
            class_2960 name,
            Supplier<String> networkProtocolVersion,
            Predicate<String> clientAcceptedVersions,
            Predicate<String> serverAcceptedVersions) {
        Objects.requireNonNull(name, "通道名");
        SimpleChannel channel = new SimpleChannel(
                name,
                Objects.requireNonNull(networkProtocolVersion, "通道 " + name + " 的版本供应者"),
                Objects.requireNonNull(clientAcceptedVersions, "通道 " + name + " 的客户端接受判据"),
                Objects.requireNonNull(serverAcceptedVersions, "通道 " + name + " 的服务端接受判据"));
        SimpleChannel previous = CHANNELS.putIfAbsent(name, channel);
        if (previous != null) {
            throw new IllegalStateException("NETWORK_CHANNEL_DUPLICATE: 通道 " + name
                    + " 已经被登记过（同名通道重复登记是模组冲突，不是加载器可协调的降级场景）；"
                    + "先登记的那一条仍在，新的一条被拒");
        }
        return channel;
    }

    /**
     * 建一条<b>事件式</b>通道（上游 {@code newEventChannel}，architectury 这类制品用它）。
     *
     * <p>上游的四个参数：通道名、把入站包变成事件的供应者、客户端/服务端各自的版本接受判据。
     * 我们照收、照存，并<b>记一条能力缺口</b>：通道不会有入站包，所以挂上去的处理器不会被触发——
     * 这件事必须在启动摘要里读得到，否则模组看起来「注册成功、只是永远收不到消息」。
     *
     * <p>同名通道重复登记与 {@link #newSimpleChannel} 同一口径：那是模组冲突，显式拒绝。
     */
    public static EventNetworkChannel newEventChannel(
            class_2960 name,
            Supplier<NetworkEvent> eventSupplier,
            Predicate<String> clientAcceptedVersions,
            Predicate<String> serverAcceptedVersions) {
        Objects.requireNonNull(name, "通道名");
        Objects.requireNonNull(eventSupplier, "通道 " + name + " 的事件供应者");
        Objects.requireNonNull(clientAcceptedVersions, "通道 " + name + " 的客户端接受判据");
        Objects.requireNonNull(serverAcceptedVersions, "通道 " + name + " 的服务端接受判据");
        EventNetworkChannel channel = new EventNetworkChannel(name, eventSupplier);
        EventNetworkChannel previous = EVENT_CHANNELS.putIfAbsent(name, channel);
        if (previous != null) {
            throw new IllegalStateException("NETWORK_CHANNEL_DUPLICATE: 事件通道 " + name
                    + " 已经被登记过（同名通道重复登记是模组冲突，不是加载器可协调的降级场景）");
        }
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented(name.method_12836(),
                "NetworkRegistry#newEventChannel",
                "事件通道的收发（没有入站连接，通道事件永远不会被派发；addListener 的处理器不会被执行）");
        return channel;
    }

    /**
     * 链式建通道的入口（上游的 {@code NetworkRegistry.ChannelBuilder.named(...)}）。
     *
     * <p>模组写成 {@code NetworkRegistry.ChannelBuilder.named(id).networkProtocolVersion(...)...simpleChannel()}，
     * 所以 {@code ChannelBuilder} 必须是本类的<b>静态内部类</b>、{@code named} 必须是<b>静态</b>方法：
     * 少一个 static，模组字节里的 {@code INVOKESTATIC} 就是 {@code IncompatibleClassChangeError}。
     */
    public static class ChannelBuilder {

        private class_2960 channelName;

        private Supplier<String> networkProtocolVersion;

        private Predicate<String> clientAcceptedVersions;

        private Predicate<String> serverAcceptedVersions;

        public ChannelBuilder() {}

        public static ChannelBuilder named(class_2960 name) {
            ChannelBuilder builder = new ChannelBuilder();
            builder.channelName = Objects.requireNonNull(name, "通道名");
            return builder;
        }

        public ChannelBuilder networkProtocolVersion(Supplier<String> version) {
            this.networkProtocolVersion = Objects.requireNonNull(version, "版本供应者");
            return this;
        }

        public ChannelBuilder clientAcceptedVersions(Predicate<String> accepted) {
            this.clientAcceptedVersions = Objects.requireNonNull(accepted, "客户端接受判据");
            return this;
        }

        public ChannelBuilder serverAcceptedVersions(Predicate<String> accepted) {
            this.serverAcceptedVersions = Objects.requireNonNull(accepted, "服务端接受判据");
            return this;
        }

        /**
         * 建出通道。
         *
         * <p>四项缺一项就是模组的链式调用没走完——上游会在后面某处 NPE，我们把缺的那一项名字说出来，
         * 因为「链式调用漏了一步」在日志上看到的通常只有一条与被调用处无关的 NPE。
         */
        public SimpleChannel simpleChannel() {
            requirePresent(channelName, "named(...)");
            requirePresent(networkProtocolVersion, "networkProtocolVersion(...)");
            requirePresent(clientAcceptedVersions, "clientAcceptedVersions(...)");
            requirePresent(serverAcceptedVersions, "serverAcceptedVersions(...)");
            return newSimpleChannel(channelName, networkProtocolVersion, clientAcceptedVersions, serverAcceptedVersions);
        }

        private static void requirePresent(Object value, String step) {
            if (value == null) {
                throw new IllegalStateException("NETWORK_BUILDER_INCOMPLETE: NetworkRegistry.ChannelBuilder 少了 "
                        + step + " 这一步；链式调用没走完的通道无法建出来");
            }
        }
    }
}
