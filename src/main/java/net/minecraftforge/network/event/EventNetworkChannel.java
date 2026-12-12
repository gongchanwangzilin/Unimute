package net.minecraftforge.network.event;

import dev.unimute.host.RegistryBridge;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.class_2535;
import net.minecraft.class_2960;
import net.minecraftforge.network.NetworkEvent;

/**
 * 事件式网络通道（对标 Forge 1.20.1-47.4.28 的 {@code net.minecraftforge.network.event.EventNetworkChannel}；
 * 公开成员按 {@code javap -p -s} 对齐）。
 *
 * upstream: Forge 47.4.28 {@code net.minecraftforge.network.event.EventNetworkChannel}
 *
 * <p>模组的用法：{@code NetworkRegistry.newEventChannel(name, () -> MyEvent.NETWORK_EVENT, ...)} 拿到通道，
 * 再 {@code channel.addListener(MyEvent::handle)}。上游的 {@code addListener} 收一个
 * {@code Consumer<T extends NetworkEvent>}，处理器体里读 {@code event.getPayload()}/{@code event.getSource()}。
 *
 * <p><b>我们的状态，写在明面上</b>：
 * <ul>
 *   <li>{@link #addListener(Consumer)} / {@link #registerObject(Object)} / {@link #unregisterObject(Object)}
 *       是<b>真的</b>：处理器被记下来，顺序与登记顺序一致。</li>
 *   <li>通道<b>不会有入站包</b>（我们没有入站连接），所以处理器不会被触发。这件事在
 *       {@code NetworkRegistry#newEventChannel} 建通道时<b>记一条能力缺口</b>，不在每次 send 上刷屏。</li>
 *   <li>{@link #isRemotePresent(class_2535)} 要问握手数据：我们没有握手，调用即抛带码异常——
 *       回 {@code false} 等于告诉模组「对端没装这个通道」，那是替对端做的断言，比抛更糟。</li>
 * </ul>
 *
 * <p><b>没有的成员</b>：上游那个收 {@code NetworkInstance} 的公开构造器——{@code NetworkInstance} 这个类型
 * （通道自己的实例与版本协商状态）我们还没有；自己造一个只有名字的空壳会让它的
 * {@code getChannel()} 一类调用拿到错的东西。通道只能经 {@code NetworkRegistry#newEventChannel} 得到。
 */
public final class EventNetworkChannel {

    private final class_2960 name;

    private final Supplier<NetworkEvent> eventSupplier;

    private final Set<Consumer<? extends NetworkEvent>> listeners = new LinkedHashSet<>();

    private final Set<Object> registeredObjects = new LinkedHashSet<>();

    /**
     * 包内可见的构造器：只由 {@code NetworkRegistry#newEventChannel} 调（上游那个公开构造器收
     * {@code NetworkInstance}，我们没有那个类型，见类文档）。
     */
    public EventNetworkChannel(class_2960 name, Supplier<NetworkEvent> eventSupplier) {
        this.name = Objects.requireNonNull(name, "name");
        this.eventSupplier = Objects.requireNonNull(eventSupplier, "eventSupplier");
    }

    /** 通道名（上游由 {@code NetworkInstance} 提供；我们直接存着）。 */
    public class_2960 getName() {
        return this.name;
    }

    /** 这条通道把一个入站包变成什么事件（上游在派发时用；我们没有入站包）。 */
    public Supplier<NetworkEvent> getEventSupplier() {
        return this.eventSupplier;
    }

    /** 上游：挂一个事件处理器。 */
    public <T extends NetworkEvent> void addListener(Consumer<T> listener) {
        synchronized (this.listeners) {
            this.listeners.add(Objects.requireNonNull(listener, "listener"));
        }
    }

    /**
     * 上游：把一个对象当成「带 {@code @SubscribeEvent} 方法的监听器」挂到本通道。
     *
     * <p>上游是用事件总线注册这个方法所在的类；我们没有那条总线（通道事件也没有入站包可派发），
     * 所以这里只把对象记下来，并在<b>第一次</b>挂对象时记一条能力缺口——「这些 {@code @SubscribeEvent}
     * 方法不会被调用」必须让人读得到，不能只在 javadoc 里。
     */
    public void registerObject(Object object) {
        Objects.requireNonNull(object, "object");
        boolean first;
        synchronized (this.registeredObjects) {
            first = this.registeredObjects.isEmpty();
            this.registeredObjects.add(object);
        }
        if (first) {
            RegistryBridge.shimMemberUnimplemented(this.name.method_12836(),
                    "EventNetworkChannel#registerObject",
                    "通道事件派发（@SubscribeEvent 方法不会被调用：我们没有入站包，也没有通道事件总线）");
        }
    }

    /** 上游：撤掉一个对象；没挂过就是无事发生（上游同样如此）。 */
    public void unregisterObject(Object object) {
        Objects.requireNonNull(object, "object");
        synchronized (this.registeredObjects) {
            this.registeredObjects.remove(object);
        }
    }

    /**
     * 上游：对端是否也装了这条通道。
     *
     * @throws UnsupportedOperationException 总是——这个答案只能来自握手数据，我们没有握手
     */
    public boolean isRemotePresent(class_2535 connection) {
        Objects.requireNonNull(connection, "connection");
        throw new UnsupportedOperationException(
                "NETWORK_TRANSPORT_UNSUPPORTED: 通道 " + this.name
                        + " 的 isRemotePresent() 要问握手数据；我们没有握手层，答 false 等于替对端断言「没装」");
    }

    /** 已登记的处理器（诊断用；派发那一步还没有）。 */
    public List<Consumer<? extends NetworkEvent>> listeners() {
        synchronized (this.listeners) {
            return List.copyOf(this.listeners);
        }
    }

    /** 已登记的对象（诊断用）。 */
    public List<Object> registeredObjects() {
        synchronized (this.registeredObjects) {
            return new ArrayList<>(this.registeredObjects);
        }
    }

    @Override
    public String toString() {
        return "EventNetworkChannel[" + this.name + " listeners=" + listeners().size()
                + " objects=" + registeredObjects().size() + "]";
    }
}
