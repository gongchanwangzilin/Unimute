package net.minecraftforge.common.util;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.util.NonNullPredicate}。
 *
 * <p>上游用它当 {@code LazyOptional#filter} 的形参。
 */
@FunctionalInterface
public interface NonNullPredicate<T> {

    /** 判一个值。 */
    boolean test(T value);
}
