package dev.unimute.host.shims;

import dev.unimute.host.EventDispatch;
import dev.unimute.host.ForgeBusBridge;
import java.util.function.Consumer;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.GenericEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.eventbus.api.IEventBusInvokeDispatcher;

/**
 * Forge 事件总线的实现：{@code FMLJavaModLoadingContext.get().getModEventBus()} 与
 * {@code MinecraftForge.EVENT_BUS} 拿到的是<b>同一个</b>实例。
 *
 * <p><b>为什么它是源码类而不是运行期生成的字节</b>：它实现的 {@link IEventBus} 由宿主加载器独占定义，
 * 而这个类必须由<b>同一个</b>加载器定义，否则「它实现的接口」与「模组看到的接口」是两个不同的
 * {@code Class}，跨模组登记监听器时直接 {@code IllegalAccessError}。
 *
 * <p><b>上游语义与我们的边界</b>：
 * <ul>
 *   <li>{@code register}/{@code unregister}/{@code addListener} 的全部重载都是真的：登记进
 *       {@link ForgeBusBridge}，逐条进入加载报告（谁登记了、什么形态、为什么派发不到）。</li>
 *   <li>{@code post(Event)} 是真的：交给 {@link EventDispatch}，按 {@code EventPriority} 顺序调用已登记的
 *       监听器，返回值是上游语义「事件可取消且已被取消」。模组自己的事件类（继承我们这份 {@code Event}）
 *       同样能被派发——这正是 {@code MinecraftForge.EVENT_BUS.post(new MyEvent(...))} 的用法。</li>
 *   <li>{@code post(Event, IEventBusInvokeDispatcher)} <b>未实现</b>：那个重载要求按调用方给的调度器逐条
 *       包装调用，而 {@code IEventListener} 实例我们没有（派发机持有的是反射方法与 {@code Consumer}）。
 *       抛 {@link UnsupportedOperationException} 并说清原因，而不是静默忽略传入的调度器。</li>
 *   <li>{@code start}/{@code shutdown} 是空实现且不抛：我们没有队列与派发线程，它们没有可做的事；
 *       这一点写在方法注释里，不是静默跳过。</li>
 * </ul>
 */
public final class ForgeEventBus implements IEventBus {

    /**
     * 全进程唯一的实例：所有拿到它的模组登记在同一张表上。
     *
     * <p>字段类型声明成 {@link IEventBus}（不是 {@code ForgeEventBus}）不是风格问题：生成出来的
     * {@code FMLJavaModLoadingContext#getModEventBus()} 用 {@code GETSTATIC ... INSTANCE:LIEventBus;}
     * 取它，字段描述符必须逐字相同，否则运行期是 {@code NoSuchFieldError}。
     */
    public static final IEventBus INSTANCE = new ForgeEventBus();

    private ForgeEventBus() {}

    /** 我方的单例（供体内代码直接取，不经反射）。 */
    public static IEventBus instance() {
        return INSTANCE;
    }

    @Override
    public void register(Object target) {
        ForgeBusBridge.addListener(target);
    }

    @Override
    public void unregister(Object target) {
        ForgeBusBridge.removeListener(target);
    }

    @Override
    public <T extends Event> void addListener(Consumer<T> listener) {
        ForgeBusBridge.addListenerConsumer(listener, EventPriority.NORMAL.name());
    }

    @Override
    public <T extends Event> void addListener(EventPriority priority, Consumer<T> listener) {
        ForgeBusBridge.addListener(priority.name(), listener);
    }

    @Override
    public <T extends Event> void addListener(EventPriority priority, boolean receiveCancelled, Consumer<T> listener) {
        ForgeBusBridge.addListener("consumer@" + priority + cancelPolicy(receiveCancelled), listener);
    }

    @Override
    public <T extends Event> void addListener(
            EventPriority priority, boolean receiveCancelled, Class<T> eventType, Consumer<T> listener) {
        ForgeBusBridge.addListener("consumer@" + priority + cancelPolicy(receiveCancelled)
                + " type=" + eventType.getName(), listener);
    }

    @Override
    public <T extends GenericEvent<? extends F>, F> void addGenericListener(
            Class<F> genericClassFilter, Consumer<T> listener) {
        addGenericListener(genericClassFilter, EventPriority.NORMAL, false, null, listener);
    }

    @Override
    public <T extends GenericEvent<? extends F>, F> void addGenericListener(
            Class<F> genericClassFilter, EventPriority priority, Consumer<T> listener) {
        addGenericListener(genericClassFilter, priority, false, null, listener);
    }

    @Override
    public <T extends GenericEvent<? extends F>, F> void addGenericListener(
            Class<F> genericClassFilter, EventPriority priority, boolean receiveCancelled, Consumer<T> listener) {
        addGenericListener(genericClassFilter, priority, receiveCancelled, null, listener);
    }

    @Override
    public <T extends GenericEvent<? extends F>, F> void addGenericListener(
            Class<F> genericClassFilter, EventPriority priority, boolean receiveCancelled, Class<T> eventType,
            Consumer<T> listener) {
        String form = "generic@" + priority + cancelPolicy(receiveCancelled)
                + " filter=" + genericClassFilter.getName()
                + (eventType == null ? "" : " type=" + eventType.getName());
        ForgeBusBridge.addListener(form, listener);
    }

    @Override
    public boolean post(Event event) {
        return EventDispatch.post(event);
    }

    @Override
    public boolean post(Event event, IEventBusInvokeDispatcher dispatcher) {
        throw new UnsupportedOperationException(
                "带调度器的 post(Event, IEventBusInvokeDispatcher) 未实现：上游按调用方给的调度器逐条包装调用，"
                        + "而我们的派发机持有的是反射方法与 Consumer，不是 IEventListener 实例。"
                        + "忽略传入的调度器去派发会让调用方的包装逻辑静默失效，所以这里明确拒绝："
                        + "post(" + event + ", " + dispatcher + ")");
    }

    /** 空实现：我们没有派发线程与事件队列，没有可启的东西。 */
    @Override
    public void start() {}

    /** 空实现：同上，没有可停的东西。 */
    @Override
    public void shutdown() {}

    private static String cancelPolicy(boolean receiveCancelled) {
        return receiveCancelled ? "+cancelled" : "";
    }
}
