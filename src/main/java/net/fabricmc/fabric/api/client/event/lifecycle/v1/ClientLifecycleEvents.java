package net.fabricmc.fabric.api.client.event.lifecycle.v1;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.class_310;

/**
 * 上游 {@code fabric-lifecycle-events-v1 2.2.22+1802ada577}（Minecraft 1.20.1）的
 * {@code ClientLifecycleEvents}。
 *
 * <p><b>依据</b>：{@code fabric-lifecycle-events-v1-2.2.22+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：{@code final class}、私有构造器、两个静态 {@code Event} 字段、两个嵌套接口。
 *
 * <h2>对齐情况</h2>
 *
 * <p><b>两个事件对象与两个嵌套接口全部实现，无未实现成员</b>：
 *
 * <ul>
 *   <li>{@code CLIENT_STARTED}：{@code onClientStarted(MinecraftClient class_310)}，客户端初始化完成；</li>
 *   <li>{@code CLIENT_STOPPING}：{@code onClientStopping(MinecraftClient class_310)}，客户端开始关闭。</li>
 * </ul>
 *
 * <p>两者都是 void 回调，按注册顺序调用全部监听器（聚合由 {@link EventFactory#createArrayBacked} 完成），
 * 一条监听器抛异常会打断其余监听器——所以不吞异常。
 *
 * <h2>派发现状（不藏）</h2>
 *
 * <p>宿主当前没有调用这两个事件的派发点：客户端启动/关闭的时机在我们自己的引导链里，还没接上
 * {@code CLIENT_STARTED} / {@code CLIENT_STOPPING} 的调用。模组注册的回调因此不会执行，
 * 这一条属于「本次加载我们放弃了什么」那一栏（与 {@code ClientTickEvents} 不同：tick 有派发点，生命周期还没有）。
 */
public final class ClientLifecycleEvents {

    private ClientLifecycleEvents() {
    }

    /** 客户端初始化完成。 */
    public static final Event<ClientStarted> CLIENT_STARTED = EventFactory.createArrayBacked(ClientStarted.class,
            listeners -> client -> {
                for (ClientStarted listener : listeners) {
                    listener.onClientStarted(client);
                }
            });

    /** 客户端开始关闭。 */
    public static final Event<ClientStopping> CLIENT_STOPPING = EventFactory.createArrayBacked(ClientStopping.class,
            listeners -> client -> {
                for (ClientStopping listener : listeners) {
                    listener.onClientStopping(client);
                }
            });

    /** 客户端启动完成。 */
    public interface ClientStarted {

        void onClientStarted(class_310 client);
    }

    /** 客户端开始关闭。 */
    public interface ClientStopping {

        void onClientStopping(class_310 client);
    }
}
