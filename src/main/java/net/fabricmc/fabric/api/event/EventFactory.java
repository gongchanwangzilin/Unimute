package net.fabricmc.fabric.api.event;

import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import net.minecraft.class_2960;

/**
 * 上游 {@code fabric-api 0.92.12} 的 {@code EventFactory}：造出 {@link Event} 的实例。
 *
 * <p>{@link #createArrayBacked} 是语料里被引用最多的一条（181 次 {@code EventFactory} 引用里，
 * 163 次是它）：它把 {@code listeners -> 聚合实例} 的映射交给我们，注册表按数组语义依次调。
 * 我们就是照这个语义实现的——**数组语义 = 全部监听器都按顺序被调用**。
 */
public final class EventFactory {

    private EventFactory() {
    }

    /** 无默认行为的数组式子事件：监听器列表为空时 {@code invoker()} 返回的实例什么都不做。 */
    @SuppressWarnings("unchecked")
    public static <T> Event<T> createArrayBacked(Class<? super T> type, Function<T[], T> implementation) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(implementation, "implementation");
        return new ArrayBacked<>((Class<T>) type, null, implementation);
    }

    /**
     * 带默认实例的数组式事件：**一个监听器都没有时**用 {@code emptyInvoker}，有监听器时只调监听器。
     *
     * <p>把 {@code emptyInvoker} 当成一个普通监听器注册进去是错的——那会让它在有监听器时也被调用，
     * 于是「没人监听」与「有人监听」两种情形给出的结果混在一起。
     */
    @SuppressWarnings("unchecked")
    public static <T> Event<T> createArrayBacked(Class<T> type, T emptyInvoker, Function<T[], T> implementation) {
        Objects.requireNonNull(emptyInvoker, "emptyInvoker");
        return new ArrayBacked<>((Class<T>) type, emptyInvoker, implementation);
    }

    /** 多阶段事件：阶段名只影响派发顺序（见 {@link Event#addPhaseOrdering}）。 */
    public static <T> Event<T> createWithPhases(Class<? super T> type, Function<T[], T> implementation,
            class_2960... phases) {
        Event<T> created = createArrayBacked(type, implementation);
        for (int i = 1; i < phases.length; i++) {
            created.addPhaseOrdering(phases[i - 1], phases[i]);
        }
        return created;
    }

    /** 调试用的处理器名：我们还没有剖析面，直接抛，不编一个名字。 */
    public static String getHandlerName(Object handler) {
        throw new UnsupportedOperationException("事件处理器的调试名还没有承载: " + handler);
    }

    /** 剖析开关：我们没有剖析面，如实回答「关」，这不是假值。 */
    public static boolean isProfilingEnabled() {
        return false;
    }

    /** 上游用它让缓存失效；我们的缓存按注册失效，这里无事可做。 */
    public static void invalidate() {
        // 每个事件对象在注册时自己置脏，没有全局缓存可失效。
    }

    /** 数组语义的聚合：监听器按顺序放进数组，再交给模组给的映射。 */
    private static final class ArrayBacked<T> extends Event<T> {

        private final Class<T> type;
        private final T emptyInvoker;
        private final Function<T[], T> implementation;

        ArrayBacked(Class<T> type, T emptyInvoker, Function<T[], T> implementation) {
            this.type = type;
            this.emptyInvoker = emptyInvoker;
            this.implementation = implementation;
        }

        @Override
        @SuppressWarnings("unchecked")
        protected T combine(List<T> ordered) {
            if (ordered.isEmpty() && emptyInvoker != null) {
                return emptyInvoker;
            }
            T[] array = (T[]) java.lang.reflect.Array.newInstance(type, ordered.size());
            return implementation.apply(ordered.toArray(array));
        }

        @Override
        public void register(T listener) {
            register(DEFAULT_PHASE, listener);
        }
    }
}
