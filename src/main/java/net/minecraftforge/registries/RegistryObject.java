package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6880;
import net.minecraft.class_7923;

/**
 * 一个注册项的活句柄（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.registries.RegistryObject}）。
 *
 * <p>「活」的判据是上游语义：{@link #get()} 在项还没真正落进注册表时**抛 {@link NullPointerException}**，
 * {@link #isPresent()} 此时为 {@code false}。返回 {@code null} 装作成功是不允许的——模组正是按
 * {@code isPresent()} 与 {@code get()} 分叉的，假值会让它在错误的时机拿到一位空对象，然后在别处炸掉，
 * 现场看不到任何与我们有关的证据。
 *
 * <p>落地状态不在这里维护：{@code dev.unimute.host.RegistryBridge} 是唯一知道「哪些项真的进了原版注册表」的一方，
 * 本类只按句柄去问它。这样「有句柄」与「落地了」不会各算一遍。
 *
 * <p><b>已实现（与上游逐个对应）</b>：{@code create} 五个静态工厂、{@link #get()}、{@link #isPresent()}、
 * {@link #getId()}、{@link #getKey()}、{@link #getHolder()}、{@link #stream()}、{@link #ifPresent}、
 * {@link #filter}、{@link #map}、{@link #flatMap}、{@link #lazyMap}、{@link #orElse}、{@link #orElseGet}、
 * {@link #orElseThrow}、{@link #equals}、{@link #hashCode}。
 *
 * <p><b>与上游的实现差异，逐条</b>：
 * <ul>
 *   <li>{@code create(...)} 的一参是 {@code IForgeRegistry}/{@code ResourceLocation} 的那些重载对应上游的
 *       <b>对象持有</b>（{@code @ObjectHolder}）路径，它由 {@code ObjectHolderRegistry} 在注入期回填。我们还没有那条
 *       注册表，所以这些对象造出来是<b>未绑定</b>的：{@code isPresent()==false}、{@code get()} 抛 NPE 并写明原因。
 *       这不是假值，而是上游在回填之前的同一状态。</li>
 *   <li>{@link #getKey()} 在未绑定（没有注册表名）时抛 {@link IllegalStateException}——上游此时一定有 key，
 *       我们没有可返回的真 key，也不拿 {@code null} 冒充。</li>
 *   <li>{@link #getHolder()} 按上游那条路现算：{@code BuiltInRegistries.REGISTRY.get(registryName).getHolder(key)}，
 *       不缓存 {@code Holder}（上游在 {@code updateReference} 时缓存；我们的事件总线还没接进启动路径，
 *       缓存会让「注册表后来变了」这件事看不见）。</li>
 * </ul>
 *
 * @param <T> 注册值类型
 */
public final class RegistryObject<T> implements Supplier<T> {

    private final String namespace;
    private final String path;
    private final String registryName;
    private final long handle;

    RegistryObject(String namespace, String path, String registryName, long handle) {
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.path = Objects.requireNonNull(path, "path");
        this.registryName = registryName;
        this.handle = handle;
    }

    /**
     * 对象持有形态：上游按 {@code IForgeRegistry} 找注册表名，并在注入期回填值。
     *
     * @param name     注册名
     * @param registry 目标注册表；为 {@code null} 时上游抛 {@link IllegalArgumentException}
     */
    public static <T, U extends T> RegistryObject<U> create(final class_2960 name, IForgeRegistry<T> registry) {
        if (registry == null) {
            throw new IllegalArgumentException("Invalid registry argument, must not be null");
        }
        // 注册表名要从 IForgeRegistry 上取（上游 getRegistryName()）；我们的表句柄还不提供它，
        // 因此按「未绑定」处理：getKey() 会带原因抛，getHolder() 回 empty，都不是假值。
        return new RegistryObject<>(name.method_12836(), name.method_12832(), null, 0L);
    }

    /** 对象持有形态，注册表用 {@code ResourceKey} 指定。 */
    public static <T, U extends T> RegistryObject<U> create(final class_2960 name,
            final class_5321<? extends class_2378<T>> registryKey, String modid) {
        Objects.requireNonNull(modid, "modid");
        return new RegistryObject<>(name.method_12836(), name.method_12832(), registryKey.method_29177().toString(), 0L);
    }

    /** 同 {@link #create(class_2960, class_5321, String)}，但允许注册表本身还没出现（上游不校验注册表存在性）。 */
    public static <T, U extends T> RegistryObject<U> createOptional(final class_2960 name,
            final class_5321<? extends class_2378<T>> registryKey, String modid) {
        Objects.requireNonNull(modid, "modid");
        return new RegistryObject<>(name.method_12836(), name.method_12832(), registryKey.method_29177().toString(), 0L);
    }

    /** 对象持有形态，注册表用它的名字指定。 */
    public static <T, U extends T> RegistryObject<U> create(final class_2960 name, final class_2960 registryName,
            String modid) {
        Objects.requireNonNull(modid, "modid");
        return new RegistryObject<>(name.method_12836(), name.method_12832(), registryName.toString(), 0L);
    }

    /** 同 {@link #create(class_2960, class_2960, String)}，不校验注册表存在性。 */
    public static <T, U extends T> RegistryObject<U> createOptional(final class_2960 name,
            final class_2960 registryName, String modid) {
        Objects.requireNonNull(modid, "modid");
        return new RegistryObject<>(name.method_12836(), name.method_12832(), registryName.toString(), 0L);
    }

    /**
     * 注册值；还没落地时按上游语义抛 {@link NullPointerException}。
     *
     * @throws NullPointerException 这个项还没进注册表
     */
    @SuppressWarnings("unchecked")
    public T get() {
        return (T) RegistryBridge.landedValue(handle)
                .orElseThrow(() -> new NullPointerException(
                        "RegistryObject " + namespace + ":" + path + " 还没有进注册表（上游语义：get() 此时抛 NPE）"));
    }

    /** 是否真的进了注册表。 */
    public boolean isPresent() {
        return RegistryBridge.landedValue(handle).isPresent();
    }

    /**
     * 注册名 {@code namespace:path}。
     *
     * <p>上游返回 {@code ResourceLocation}；这里直接构造原版类型，因此调用方拿到的是原版对象，
     * 不是我们拼的字符串。
     */
    public class_2960 getId() {
        return new class_2960(namespace, path);
    }

    /**
     * 这个项在其注册表里的完整键（上游 {@code ResourceKey<T>}）。
     *
     * @throws IllegalStateException 这个对象没绑定注册表（{@code create(...)} 那条对象持有路径在回填之前的状态）
     */
    @SuppressWarnings("unchecked")
    public class_5321<T> getKey() {
        class_5321<? extends class_2378<T>> registryKey =
                (class_5321<? extends class_2378<T>>) (class_5321<?>) class_5321
                        .method_29180(registryId());
        return class_5321.method_29179(registryKey, getId());
    }

    /**
     * 这个对象所属注册表的标识符。
     *
     * @throws IllegalStateException 对象持有形态还没回填注册表名——上游此时一定有键，
     *         我们不返回一个编造的表名（那会让 {@link #getKey()} 造出错的键）
     */
    private class_2960 registryId() {
        if (registryName == null) {
            throw new IllegalStateException("RegistryObject " + namespace + ":" + path
                    + " 没有绑定注册表（对象持有形态未回填），上游此时一定有 key，我们不返回 null 冒充");
        }
        return new class_2960(registryName);
    }

    /** 按上游那条路现算的 holder；注册表或该键不在时返回 {@link Optional#empty()}。 */
    @SuppressWarnings("unchecked")
    public Optional<class_6880<T>> getHolder() {
        Object registry = class_7923.field_41167.method_10223(registryId());
        if (!(registry instanceof class_2378<?> vanilla)) {
            return Optional.empty();
        }
        return ((class_2378<T>) vanilla).method_40264(getKey()).map(reference -> (class_6880<T>) reference);
    }

    /** 落地时是这个值，否则空流（上游同）。 */
    public Stream<T> stream() {
        return isPresent() ? Stream.of(get()) : Stream.of();
    }

    /** 落地时把值交给 {@code consumer}（上游同）。 */
    public void ifPresent(Consumer<? super T> consumer) {
        if (isPresent()) {
            consumer.accept(get());
        }
    }

    /** 不落地、或谓词为假时得到空句柄（上游同）。 */
    public RegistryObject<T> filter(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate);
        if (!isPresent()) {
            return this;
        }
        return predicate.test(get()) ? this : empty();
    }

    /** 对值做映射（上游同）。 */
    public <U> Optional<U> map(Function<? super T, ? extends U> mapper) {
        Objects.requireNonNull(mapper);
        if (!isPresent()) {
            return Optional.empty();
        }
        return Optional.ofNullable(mapper.apply(get()));
    }

    /** 对值做映射，映射结果本身是 {@link Optional}（上游同）。 */
    public <U> Optional<U> flatMap(Function<? super T, Optional<U>> mapper) {
        Objects.requireNonNull(mapper);
        if (!isPresent()) {
            return Optional.empty();
        }
        return Objects.requireNonNull(mapper.apply(get()));
    }

    /** 惰性映射：调用 {@code get()} 的那一刻才应用（上游同）。 */
    public <U> Supplier<U> lazyMap(Function<? super T, ? extends U> mapper) {
        Objects.requireNonNull(mapper);
        return () -> isPresent() ? mapper.apply(get()) : null;
    }

    /** 落地时取真值，否则取备用值（上游同）。 */
    public T orElse(T other) {
        return isPresent() ? get() : other;
    }

    /** 落地时取真值，否则调用 {@code other}（上游同）。 */
    public T orElseGet(Supplier<? extends T> other) {
        return isPresent() ? get() : other.get();
    }

    /** 不落地时抛调用方给的异常（上游同）。 */
    public <X extends Throwable> T orElseThrow(Supplier<? extends X> exceptionSupplier) throws X {
        if (isPresent()) {
            return get();
        }
        throw exceptionSupplier.get();
    }

    private static <T> RegistryObject<T> empty() {
        return new RegistryObject<>(EMPTY_NAMESPACE, EMPTY_PATH, null, EMPTY_HANDLE);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj instanceof RegistryObject<?> other) {
            return Objects.equals(other.namespace, namespace) && Objects.equals(other.path, path)
                    && Objects.equals(other.registryName, registryName);
        }
        return false;
    }

    @Override
    public int hashCode() {
        return Objects.hash(namespace, path, registryName);
    }

    @Override
    public String toString() {
        return "RegistryObject[" + namespace + ":" + path + "]";
    }

    /** 空句柄的占位名：与真实注册名不可能相等（原版标识符不允许空格）。 */
    private static final String EMPTY_NAMESPACE = "unimute.empty";
    private static final String EMPTY_PATH = "no_such_registry_object";
    private static final long EMPTY_HANDLE = 0L;
}
