package net.minecraftforge.common.util;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.util.NonNullSupplier}。
 *
 * <p>它和 {@code java.util.function.Supplier} 在字节上只有一个返回类型标注的区别，但**模组的 lambda 会以这个
 * 名字被链接**：{@code LazyOptional.of(() -> handler)} 的形参类型就是它。少这个接口，那一句在链接期
 * 变成 {@code NoSuchMethodError}，而报错指向模组。
 *
 * <p>上游源码是 {@code @FunctionalInterface public interface NonNullSupplier<T> { @Nonnull T get(); }}，
 * 唯一的抽象成员就是 {@link #get()}。
 */
@FunctionalInterface
public interface NonNullSupplier<T> {

    /** 取值；上游用 {@code @Nonnull} 标注「不该返回 null」，但运行期不检查（检查在消费方）。 */
    T get();
}
