package net.fabricmc.fabric.api.util;

import java.util.Objects;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 上游 {@code fabric-api-base 0.92.12} 的 {@code TriState}：三态布尔（真 / 假 / 未表态）。
 *
 * <h2>对齐情况</h2>
 *
 * <p>上游公开面：三个枚举常量与 {@code of(boolean)}、{@code of(Boolean)}、{@code get()}、
 * {@code getBoxed()}、{@code orElse(boolean)}、{@code orElseGet(BooleanSupplier)}、
 * {@code map(BooleanFunction)}、{@code orElseThrow(Supplier)}，全部实现，无未实现成员。
 * 方法与签名逐字取自 {@code fabric-api-base-0.92.12.jar} 的 {@code javap} 输出。
 *
 * <h2>语义要点</h2>
 *
 * <p>{@code DEFAULT} 是「没表态」，不是 false。{@link #get()} 在 {@code DEFAULT} 上<b>必须抛</b>——
 * 上游就是这样：把「没人说过」悄悄当 false，会让「未表态」与「明确否决」在代码里长得一样，
 * 而这两件事的后果完全相反。要容错就用 {@link #orElse(boolean)} / {@link #orElseGet} / {@link #getBoxed()}。
 */
public enum TriState {

    FALSE,
    DEFAULT,
    TRUE;

    /** 把 {@code true} 映射成 {@link #TRUE}、{@code false} 映射成 {@link #FALSE}；永远不会得到 {@link #DEFAULT}。 */
    public static TriState of(boolean value) {
        return value ? TRUE : FALSE;
    }

    /** {@code null} 表示未表态，映射成 {@link #DEFAULT}。 */
    public static TriState of(Boolean value) {
        if (value == null) {
            return DEFAULT;
        }
        return of(value.booleanValue());
    }

    /** @throws IllegalStateException 当本值是 {@link #DEFAULT} 时——未表态不能当成 false */
    public boolean get() {
        if (this == DEFAULT) {
            throw new IllegalStateException("TriState 是 DEFAULT（未表态），不能当成布尔值读");
        }
        return this == TRUE;
    }

    /** {@code null} 表示未表态。 */
    public Boolean getBoxed() {
        if (this == DEFAULT) {
            return null;
        }
        return this == TRUE;
    }

    /** {@code DEFAULT} 时取给定值。 */
    public boolean orElse(boolean other) {
        if (this == DEFAULT) {
            return other;
        }
        return this == TRUE;
    }

    /**
     * {@code DEFAULT} 时才求值给定来源：未表态时 {@code defaultSupplier} 必须被调用，已表态时不许调用它。
     */
    public boolean orElseGet(BooleanSupplier defaultSupplier) {
        Objects.requireNonNull(defaultSupplier, "defaultSupplier");
        if (this == DEFAULT) {
            return defaultSupplier.getAsBoolean();
        }
        return this == TRUE;
    }

    /** {@code DEFAULT} 时为空 {@code Optional}；否则把布尔值交给 {@code mapper}。 */
    public <T> Optional<T> map(BooleanFunction<? extends T> mapper) {
        Objects.requireNonNull(mapper, "mapper");
        if (this == DEFAULT) {
            return Optional.empty();
        }
        return Optional.of(mapper.apply(this == TRUE));
    }

    /** {@code DEFAULT} 时抛出 {@code supplier} 给的那个异常。 */
    public <X extends Throwable> boolean orElseThrow(Supplier<X> supplier) throws X {
        Objects.requireNonNull(supplier, "supplier");
        if (this == DEFAULT) {
            throw supplier.get();
        }
        return this == TRUE;
    }
}
