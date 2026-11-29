package net.minecraftforge.common.util;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.util.LazyOptional}。
 *
 * <p><b>它为什么不能拿 {@code java.util.Optional} 顶替</b>：模组把能力句柄**存起来反复用**
 * （{@code this.handler = LazyOptional.of(...)}），并在方块被移除时 {@code invalidate()} 让所有持有者
 * 一起失效；失效之后再问它必须答「没有」，而不是让持有者拿着一个已经死掉的处理器继续调用。
 * {@code Optional} 没有「延迟求值 + 失效通知」这两件事，语义完全不同。
 *
 * <p><b>照上游的语义</b>（{@code 47.4.x} 的 {@code LazyOptional}）：
 * <ul>
 *   <li>求值只发生一次，结果缓存；求值发生在第一次 {@code isPresent}/{@code orElse}/… 那一刻；</li>
 *   <li>supplier 返回 {@code null} 就是「空」，不是异常——空与「没有这个能力」在上游是同一件事；</li>
 *   <li>{@code invalidate()} 之后永久为空（不再回到 supplier 重算），并在失效那一刻逐个通知登记过的监听者；</li>
 *   <li>{@code of(null)} 立即 NPE（上游同）；{@code empty()} 是同一份单例。</li>
 * </ul>
 *
 * <p><b>没实现的</b>：上游内部的 {@code NonNullSupplier} 校验日志与 {@code byName} 缓存细节不影响语义，
 * 不复制。公开面按 {@code javap} 原文逐个实现，没有省略成员。
 */
public class LazyOptional<T> {

    /** {@code empty()} 的那一份单例：模组会拿它做身份比较，每次 new 出来的「空」在 {@code ==} 下都不相等。 */
    private static final LazyOptional<?> EMPTY = new LazyOptional<>(() -> null);

    private NonNullSupplier<T> supplier;

    private boolean resolved;

    private Optional<T> value = Optional.empty();

    private final List<NonNullConsumer<LazyOptional<T>>> listeners = new ArrayList<>();

    private LazyOptional(NonNullSupplier<T> supplier) {
        this.supplier = supplier;
    }

    /** 延迟求值：第一次需要时才调用 supplier（上游同）。 */
    public static <T> LazyOptional<T> of(NonNullSupplier<T> supplier) {
        return new LazyOptional<>(Objects.requireNonNull(supplier, "supplier"));
    }

    /** 空句柄（同一份单例）。 */
    @SuppressWarnings("unchecked")
    public static <T> LazyOptional<T> empty() {
        return (LazyOptional<T>) EMPTY;
    }

    /** 不检查的强转（上游同）：调用方声明自己知道真实类型。 */
    @SuppressWarnings("unchecked")
    public <X> LazyOptional<X> cast() {
        return (LazyOptional<X>) this;
    }

    public boolean isPresent() {
        return resolve().isPresent();
    }

    public void ifPresent(NonNullConsumer<? super T> consumer) {
        resolve().ifPresent(consumer::accept);
    }

    /** 延迟映射：**不立刻求值**，取的时候才走一步（上游 {@code lazyMap} 与 {@code map} 的区别就在这里）。 */
    public <U> LazyOptional<U> lazyMap(NonNullFunction<? super T, ? extends U> mapper) {
        Objects.requireNonNull(mapper, "mapper");
        return new LazyOptional<>(() -> resolve().map(mapper::apply).orElse(null));
    }

    public <U> Optional<U> map(NonNullFunction<? super T, ? extends U> mapper) {
        Objects.requireNonNull(mapper, "mapper");
        return resolve().map(mapper::apply);
    }

    public Optional<T> filter(NonNullPredicate<? super T> predicate) {
        Objects.requireNonNull(predicate, "predicate");
        return resolve().filter(predicate::test);
    }

    /** 求值后的值（空句柄给 {@code Optional.empty()}）。 */
    public Optional<T> resolve() {
        return compute();
    }

    public T orElse(T other) {
        return resolve().orElse(other);
    }

    public T orElseGet(NonNullSupplier<? extends T> other) {
        Objects.requireNonNull(other, "other");
        return resolve().orElseGet(other::get);
    }

    public <X extends Throwable> T orElseThrow(NonNullSupplier<? extends X> supplier) throws X {
        Objects.requireNonNull(supplier, "supplier");
        return resolve().orElseThrow(supplier::get);
    }

    /**
     * 登记失效监听：**已经失效的句柄不登记**（上游同）——登记了也永远不会被通知，
     * 悄悄留着只会让调用方以为还有人在管它。
     */
    public void addListener(NonNullConsumer<LazyOptional<T>> listener) {
        Objects.requireNonNull(listener, "listener");
        if (isPresent()) {
            listeners.add(listener);
        }
    }

    public void removeListener(NonNullConsumer<LazyOptional<T>> listener) {
        listeners.remove(listener);
    }

    /**
     * 失效：永久为空，并逐个通知登记过的监听者（通知完就清空，不能重复通知）。
     *
     * <p>已经失效时是空操作——重复失效不该再发一轮通知。
     */
    public void invalidate() {
        boolean live = isPresent();
        if (live) {
            supplier = null;
            resolved = true;
            value = Optional.empty();
            List<NonNullConsumer<LazyOptional<T>>> pending = List.copyOf(listeners);
            listeners.clear();
            pending.forEach(listener -> listener.accept(this));
        }
    }

    /** 求值一次并缓存；失效后（{@code resolved} 已置位、{@code value} 是空）不会再往回算。 */
    private synchronized Optional<T> compute() {
        if (!resolved) {
            NonNullSupplier<T> lazy = supplier;
            resolved = true;
            supplier = null;
            value = Optional.ofNullable(lazy.get());
        }
        return value;
    }

    @Override
    public String toString() {
        return "LazyOptional[" + (resolved ? String.valueOf(value) : "pending") + "]";
    }
}
