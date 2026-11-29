package net.minecraftforge.eventbus.api;

import java.util.function.Consumer;

/**
 * 事件总线接口（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.eventbus.api.IEventBus}，
 * 逐条按 {@code eventbus-6.2.33.jar} 的 {@code javap -p} 原文对齐；6.2.33 是 Forge 47.4.28 版本清单里
 * 实际随包的那一版，比 6.0.5 多 {@code fire} 两个默认方法）。
 *
 * <p>上游的公开面（原样抄下来，不按我们的语料裁剪）：
 * <pre>
 * public abstract void register(java.lang.Object);
 * public abstract &lt;T extends Event&gt; void addListener(Consumer&lt;T&gt;);
 * public abstract &lt;T extends Event&gt; void addListener(EventPriority, Consumer&lt;T&gt;);
 * public abstract &lt;T extends Event&gt; void addListener(EventPriority, boolean, Consumer&lt;T&gt;);
 * public abstract &lt;T extends Event&gt; void addListener(EventPriority, boolean, Class&lt;T&gt;, Consumer&lt;T&gt;);
 * public abstract &lt;T extends GenericEvent&lt;? extends F&gt;, F&gt; void addGenericListener(Class&lt;F&gt;, Consumer&lt;T&gt;);
 * public abstract &lt;T extends GenericEvent&lt;? extends F&gt;, F&gt; void addGenericListener(Class&lt;F&gt;, EventPriority, Consumer&lt;T&gt;);
 * public abstract &lt;T extends GenericEvent&lt;? extends F&gt;, F&gt; void addGenericListener(Class&lt;F&gt;, EventPriority, boolean, Consumer&lt;T&gt;);
 * public abstract &lt;T extends GenericEvent&lt;? extends F&gt;, F&gt; void addGenericListener(Class&lt;F&gt;, EventPriority, boolean, Class&lt;T&gt;, Consumer&lt;T&gt;);
 * public abstract void unregister(java.lang.Object);
 * public abstract boolean post(Event);
 * public abstract boolean post(Event, IEventBusInvokeDispatcher);
 * public default &lt;T extends Event&gt; T fire(T);
 * public default &lt;T extends Event&gt; T fire(T, IEventBusInvokeDispatcher);
 * public abstract void shutdown();
 * public abstract void start();
 * </pre>
 *
 * <p><b>{@code post} 返回 {@code boolean}</b>——不是 void。上一版我们写成 {@code Event post(Event)}，
 * 于是模组字节码里的 {@code post(Lnet/minecraftforge/eventbus/api/Event;)Z} 在链接期找不到方法：
 * 语料里 17 次引用全部落空，而我们的 javadoc 还写着「返回值与上游一致」。返回值类型不同在 JVM 就是两个方法，
 * 这类错只能靠抄上游原文发现。
 *
 * <p><b>实现范围</b>：{@code register}/{@code unregister}/全部 {@code addListener} 与 {@code addGenericListener}
 * 是真的登记（落到 {@code ForgeBusBridge}，逐条进加载报告）；{@code post}、{@code start}、{@code shutdown}
 * 我们没有派发机与队列，{@code post} 抛 {@link UnsupportedOperationException} 并说清原因，绝不返回假事件。
 */
public interface IEventBus {

    /** 登记一个对象上的全部 {@link SubscribeEvent} 方法。 */
    void register(Object target);

    /** 直接挂一个监听器（上游最常见的写法：{@code bus.addListener(this::onSetup)}）。 */
    <T extends Event> void addListener(java.util.function.Consumer<T> listener);

    /** 带优先级的直接监听器。 */
    <T extends Event> void addListener(EventPriority priority, java.util.function.Consumer<T> listener);

    /** {@code receiveCancelled} 形态：上游用它决定取消后的事件还发不发。 */
    <T extends Event> void addListener(EventPriority priority, boolean receiveCancelled,
            java.util.function.Consumer<T> listener);

    /** 指定事件类型的监听器。 */
    <T extends Event> void addListener(EventPriority priority, boolean receiveCancelled, Class<T> eventType,
            java.util.function.Consumer<T> listener);

    /** 泛型事件监听器（1.20.1 起上游把这一族单独列出来）。 */
    <T extends GenericEvent<? extends F>, F> void addGenericListener(Class<F> genericClassFilter,
            java.util.function.Consumer<T> listener);

    <T extends GenericEvent<? extends F>, F> void addGenericListener(Class<F> genericClassFilter, EventPriority priority,
            java.util.function.Consumer<T> listener);

    <T extends GenericEvent<? extends F>, F> void addGenericListener(Class<F> genericClassFilter, EventPriority priority,
            boolean receiveCancelled, java.util.function.Consumer<T> listener);

    <T extends GenericEvent<? extends F>, F> void addGenericListener(Class<F> genericClassFilter, EventPriority priority,
            boolean receiveCancelled, Class<T> eventType, java.util.function.Consumer<T> listener);

    /** 注销一个已登记对象。 */
    void unregister(Object target);

    /**
     * 投递一个事件；上游返回「是否有监听器取消了它」。
     *
     * <p>未实现：我们没有 Forge 事件的派发时机与事件族，所以抛而不是返回 {@code false}——
     * 返回 {@code false} 会被模组读成「投递成功、没人取消」。
     */
    boolean post(Event event);

    /** 带调用调度器的投递；同样未实现。 */
    boolean post(Event event, IEventBusInvokeDispatcher dispatcher);

    /** 关闭总线。我们没有队列与线程，本身就是空的，不抛。 */
    void shutdown();

    /** 启动总线。同上。 */
    void start();

    /**
     * 投递并返回同一事件（上游 6.2.33 的默认方法：{@code post(event); return event;}）。
     *
     * <p>它本身没有额外逻辑，所以照着实现；真正未实现的是 {@link #post(Event)}。
     */
    default <T extends Event> T fire(T event) {
        post(event);
        return event;
    }

    /** 带调度器的投递，同样原样返回事件（上游字节码：{@code post(event, dispatcher)} 然后 {@code areturn}）。 */
    default <T extends Event> T fire(T event, IEventBusInvokeDispatcher dispatcher) {
        post(event, dispatcher);
        return event;
    }
}
