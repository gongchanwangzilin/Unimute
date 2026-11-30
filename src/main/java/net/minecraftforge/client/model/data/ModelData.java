package net.minecraftforge.client.model.data;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 传给 {@code BakedModel} 的不可变数据容器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.model.data.ModelData}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * public static final ModelData EMPTY = ModelData.builder().build();
 * private final Map&lt;ModelProperty&lt;?&gt;, Object&gt; properties;
 * public Set&lt;ModelProperty&lt;?&gt;&gt; getProperties()   { return properties.keySet(); }
 * public boolean has(ModelProperty&lt;?&gt; property)     { return properties.containsKey(property); }
 * public &lt;T&gt; T get(ModelProperty&lt;T&gt; property)      { return (T) properties.get(property); }
 * public Builder derive()                            { return new Builder(this); }
 * public static Builder builder()                    { return new Builder(null); }
 * </pre>
 *
 * <p><b>全部成员按上游实现，没有骨架</b>：语料在 {@code <clinit>} 与普通方法体里都摸了它——
 * {@code ModelData.EMPTY} 被 21 个模组类取成值、{@code builder()/derive()/has()/get()} 都在方法体里被调用。
 * 常量 {@code EMPTY} 必须是真实例：上游自己的 {@code MultipartModelData.resolve} 就拿它当「这个模型没有额外数据」
 * 与 {@code null} 区分，模组也会把 {@code get(...) == null} 当「这个属性没设」。
 *
 * <p>三条容易写错、这里照上游钉住的地方：
 * <ol>
 *   <li>属性表是 {@code IdentityHashMap} 语义（{@code Builder} 里就是它）——{@code ModelProperty} 不重写
 *       {@code equals/hashCode}，用 {@code HashMap} 会在同一个键上「看起来一样但取不到」；</li>
 *   <li>{@code get} 对缺席键返回 {@code null}，不抛（上游 {@code @Nullable}）；</li>
 *   <li>{@code Builder#with} 先用属性自己的判据校验值，不合法是 {@code IllegalStateException}
 *       （上游 {@code Preconditions.checkState(property.test(value), "The provided value is invalid for this property.")}）。</li>
 * </ol>
 */
public final class ModelData {

    /** 空数据。上游写法就是 {@code builder().build()}，这里保持一致（不是 {@code new ModelData(Map.of())} 那种等价物）。 */
    public static final ModelData EMPTY = ModelData.builder().build();

    private final Map<ModelProperty<?>, Object> properties;

    private ModelData(Map<ModelProperty<?>, Object> properties) {
        this.properties = properties;
    }

    /** 已设的属性键（不可修改视图）。 */
    public Set<ModelProperty<?>> getProperties() {
        return properties.keySet();
    }

    /** 该属性是否被设过。 */
    public boolean has(ModelProperty<?> property) {
        return properties.containsKey(property);
    }

    /** 取属性值；没设过返回 {@code null}。 */
    @SuppressWarnings("unchecked")
    public <T> T get(ModelProperty<T> property) {
        return (T) properties.get(property);
    }

    /** 基于当前数据的可变副本。 */
    public Builder derive() {
        return new Builder(this);
    }

    /** 空构造器。 */
    public static Builder builder() {
        return new Builder(null);
    }

    /** 构造器。上游是 {@code public static final class Builder}，构造器私有。 */
    public static final class Builder {

        private final Map<ModelProperty<?>, Object> properties = new IdentityHashMap<>();

        private Builder(ModelData parent) {
            if (parent != null) {
                properties.putAll(parent.properties);
            }
        }

        /**
         * 设一个属性。
         *
         * @throws IllegalStateException 值没过该属性自己的判据（上游 {@code Preconditions.checkState}）
         */
        public <T> Builder with(ModelProperty<T> property, T value) {
            if (!property.test(value)) {
                throw new IllegalStateException("The provided value is invalid for this property.");
            }
            properties.put(property, value);
            return this;
        }

        /** 收成不可变快照。上游：{@code Collections.unmodifiableMap(properties)}（包一层视图，不复制）。 */
        public ModelData build() {
            return new ModelData(Collections.unmodifiableMap(properties));
        }
    }
}
