package net.minecraftforge.common.util;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.util.Lazy}。
 *
 * <p><b>它不是能力句柄</b>（那是 {@link LazyOptional}）：没有失效概念，就是给 {@code Supplier} 套一层
 * 「只算一次」。create 拿它装了上百处（`registrate` 的 {@code NonNullSupplier#lazy}、方块实体缓存字段），
 * 所以这个类型缺席时停在链接期，报错指向模组。
 *
 * <p><b>上游 javap 原文只有两个静态工厂</b>：{@code of(Supplier)} 与 {@code concurrentOf(Supplier)}；
 * {@code get()} 来自父接口 {@link Supplier}。**语义是求值一次并缓存**——缓存之后原 supplier 不再被调用，
 * 两个工厂的差别只在并发下是否安全：
 * <ul>
 *   <li>{@link #of} 不保证并发安全（上游同）：单线程初始化路径用它；</li>
 *   <li>{@link #concurrentOf} 并发安全（上游同）：两条线程同时 {@code get()} 只算一次。</li>
 * </ul>
 *
 * <p>两边都**缓存 {@code null} 结果**：上游把「算出来是 null」也当结果记住，
 * 否则每次 {@code get()} 都会重算一次，症状是「有的字段神秘地每次都是新对象」。
 */
@FunctionalInterface
public interface Lazy<T> extends Supplier<T> {

    /** 惰性包装：求值一次并缓存，不保证并发安全（上游 {@code of} 同）。 */
    static <T> Lazy<T> of(Supplier<T> supplier) {
        Objects.requireNonNull(supplier, "supplier");
        return new Lazy<>() {
            private boolean resolved;

            private T value;

            @Override
            public T get() {
                if (!resolved) {
                    value = supplier.get();
                    resolved = true;
                }
                return value;
            }
        };
    }

    /** 惰性包装：并发下也只求值一次（上游 {@code concurrentOf} 同）。 */
    static <T> Lazy<T> concurrentOf(Supplier<T> supplier) {
        Objects.requireNonNull(supplier, "supplier");
        return new Lazy<>() {
            private volatile boolean resolved;

            private volatile T value;

            @Override
            public T get() {
                if (!resolved) {
                    synchronized (this) {
                        if (!resolved) {
                            value = supplier.get();
                            resolved = true;
                        }
                    }
                }
                return value;
            }
        };
    }
}
