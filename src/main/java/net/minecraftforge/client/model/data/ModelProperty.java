package net.minecraftforge.client.model.data;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * 模型数据的键（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.data.ModelProperty}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * public class ModelProperty&lt;T&gt; implements Predicate&lt;T&gt; {
 *     private final Predicate&lt;T&gt; predicate;
 *     public ModelProperty() { this(Predicates.alwaysTrue()); }
 *     public ModelProperty(Predicate&lt;T&gt; predicate) { this.predicate = predicate; }
 *     public boolean test(T value) { return predicate.test(value); }
 * }
 * </pre>
 *
 * <p><b>全部成员按上游实现</b>：无参构造器给出「任何值都接受」的判据，单参构造器收起模组给的判据，
 * {@code test} 直接委派。这里必须是真的：{@code ModelData.Builder#with} 用它校验值，键的身份（identity）
 * 又被 {@code ModelData} 的 {@code IdentityHashMap} 拿去做键——不是一个「类型占位」能顶替的东西。
 *
 * <p>{@code Predicates.alwaysTrue()} 换成本类里的 lambda，语义相同；不引入 guava。
 */
public class ModelProperty<T> implements Predicate<T> {

    private final Predicate<T> predicate;

    /** 上游：{@code this(Predicates.alwaysTrue())}。 */
    public ModelProperty() {
        this(value -> true);
    }

    /** 上游：构造器只收起判据，不做校验。{@code predicate} 为 {@code null} 时上游会在 {@code test} 里 NPE。 */
    public ModelProperty(Predicate<T> predicate) {
        this.predicate = Objects.requireNonNull(predicate, "predicate");
    }

    @Override
    public boolean test(T value) {
        return predicate.test(value);
    }
}
