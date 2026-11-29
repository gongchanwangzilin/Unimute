package net.minecraftforge.common.util;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.util.NonNullConsumer}。
 *
 * <p>上游用它当回调形参（{@code LazyOptional#ifPresent}/{@code #addListener}）。模组传进来的 lambda
 * 按这个名字链接，所以它必须存在，不能只留 {@code java.util.function.Consumer}。
 */
@FunctionalInterface
public interface NonNullConsumer<T> {

    /** 消费一个值。 */
    void accept(T value);
}
