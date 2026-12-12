package cpw.mods.modlauncher.api;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 上游 {@code modlauncher} 的 {@code TypesafeMap}（{@code javap -p} 原文：两个构造器 +
 * {@code get(Key)} + {@code computeIfAbsent(Key, Function)}，嵌套 {@code Key<T>}）。
 *
 * <p>这是 {@code Launcher#blackboard()} 与 {@code IEnvironment} 背后的键值表。键是 {@link Key}，
 * 值按声明类型存：**取错类型会当场抛**（上游 {@code Key} 带着 {@code Class<T>}），而不是在下游某个
 * {@code ClassCastException} 里出现。
 *
 * <p>实现是真表（{@link ConcurrentHashMap}），不是空壳：模组放进去的东西拿得回来。
 */
public final class TypesafeMap {

    private final Map<Key<?>, Object> values = new ConcurrentHashMap<>();

    public TypesafeMap() {
    }

    /**
     * 上游的第二个构造器：带一个「归属」标记类。
     *
     * <p>上游用它给表一个身份标记；本宿主没有任何一处按标记分辨表（表就是 {@code Launcher} 那一张），
     * 所以这里只保留构造器形态、不保留字段——多一个上游没有的公开取值器，就是凭空多一条垫片面。
     */
    public TypesafeMap(Class<?> marker) {
    }

    /** 取一个键的值；没放过就是空。 */
    public <V> Optional<V> get(Key<V> key) {
        return Optional.ofNullable(key.type().cast(values.get(key)));
    }

    /** 没有就按给定函数算一个放进去（同一把键只算一次）。 */
    public <V> V computeIfAbsent(Key<V> key, Function<? super Key<V>, ? extends V> supplier) {
        return key.type().cast(values.computeIfAbsent(key, ignored -> supplier.apply(key)));
    }

    /**
     * 上游的键：名字 + 值类型，按 (名字, 类型) 相等。
     *
     * <p>{@code getOrCreate} 的两个静态重载都在：一个绑定到具体的表，一个绑定到表的供给者。
     */
    public static final class Key<T> implements Comparable<Key<T>> {

        private final String name;
        private final Class<T> type;

        private Key(String name, Class<T> type) {
            this.name = Objects.requireNonNull(name, "name");
            this.type = Objects.requireNonNull(type, "type");
        }

        /** 在该表里没有就建一把新键（上游语义；键的身份就是名字 + 类型，不需要表登记）。 */
        public static <V> Key<V> getOrCreate(TypesafeMap map, String name, Class<? super V> type) {
            Objects.requireNonNull(map, "map");
            return new Key<>(name, castType(type));
        }

        /** 同上，表由供给者给（上游留给懒绑定的调用方）。 */
        public static <V> java.util.function.Supplier<Key<V>> getOrCreate(
                java.util.function.Supplier<TypesafeMap> map, String name, Class<V> type) {
            Objects.requireNonNull(map, "map");
            return () -> new Key<>(name, type);
        }

        @SuppressWarnings("unchecked")
        private static <V> Class<V> castType(Class<? super V> type) {
            return (Class<V>) Objects.requireNonNull(type, "type");
        }

        public String name() {
            return name;
        }

        Class<T> type() {
            return type;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key<?> key && name.equals(key.name) && type.equals(key.type);
        }

        @Override
        public int hashCode() {
            return name.hashCode() * 31 + type.hashCode();
        }

        @Override
        public int compareTo(Key<T> other) {
            int byName = name.compareTo(other.name);
            return byName != 0 ? byName : type.getName().compareTo(other.type.getName());
        }
    }
}
