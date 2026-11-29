package net.fabricmc.fabric.api.util;

/**
 * 上游 {@code fabric-api-base 0.92.12} 的 {@code BooleanFunction}：收原始 {@code boolean} 的函数式接口。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游只有一个抽象方法 {@code R apply(boolean)}，本实现逐字对齐 {@code fabric-api-base-0.92.12.jar}
 * 的 {@code javap} 输出，无未实现成员。
 *
 * <p>之所以不用 {@code java.util.function.Predicate}/{@code Function<Boolean, R>}：形参是原始类型，
 * 与 {@link TriState#map(BooleanFunction)} 一起用时不需要装箱，而装箱会让「未表态」多出一种 {@code null} 形态。
 *
 * @param <R> 返回类型
 */
@FunctionalInterface
public interface BooleanFunction<R> {

    R apply(boolean value);
}
