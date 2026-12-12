package org.apache.logging.log4j.util;

/**
 * 上游 log4j2 2.19.0 的 {@code org.apache.logging.log4j.util.Supplier}（interface）。
 *
 * <p>它和 {@code java.util.function.Supplier} 是两个类型：{@code LogBuilder#log(Supplier[])} 与
 * {@code log(Supplier)} 用的是这一个（延迟求值）。存在理由就是那两条签名。
 *
 * <p>上游还带一个 {@code getDeclaringClass()}（2.19 里是 default 方法）；这里不声明它——
 * 我们不给默认实现，因为「谁声明了这个 supplier」只有真实现答得出。
 *
 * @param <T> 值的类型
 */
@FunctionalInterface
public interface Supplier<T> {

    /** 取值（只在真的要写这一行时才被调用）。 */
    T get();
}
