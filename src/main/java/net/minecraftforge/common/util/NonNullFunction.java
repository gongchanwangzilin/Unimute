package net.minecraftforge.common.util;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.util.NonNullFunction}。
 *
 * <p>上游用它当 {@code LazyOptional#map}/{@code #lazyMap} 的形参；{@code ICapabilityProvider} 家族里也有
 * 以它做形参的方法。形参类型参与方法描述符，少这个接口那一族方法就整体链接不上。
 */
@FunctionalInterface
public interface NonNullFunction<T, R> {

    /** 映射一个值。 */
    R apply(T value);
}
