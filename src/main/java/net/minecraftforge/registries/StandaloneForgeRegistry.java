package net.minecraftforge.registries;

import com.mojang.serialization.Codec;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraft.class_6880;
import net.minecraftforge.registries.tags.IReverseTag;
import net.minecraftforge.registries.tags.ITag;
import net.minecraftforge.registries.tags.ITagManager;

/**
 * 一张<b>独立</b>的 Forge 注册表：不挂在原版注册表上，名字与内容都在本类里（对标 Forge 1.20.1-47.4.28
 * 里由 {@code ForgeRegistries.init()} 经 {@code DeferredRegister.create(ResourceKey, "forge")} 建出来的那几张表：
 * {@code forge:global_loot_modifier_serializers}、{@code forge:entity_data_serializers}、
 * {@code forge:biome_modifier_serializers}、{@code forge:structure_modifier_serializers}、
 * {@code forge:fluid_type}、{@code forge:holder_set_type}、{@code forge:display_contexts}）。
 *
 * <p><b>为什么需要它</b>：原版 1.20.1 里根本没有这几张表——它们是 Forge 自己建的。宿主的
 * {@code dev.unimute.host.RegistryBridge} 只认原版注册表（按 {@code BuiltInRegistries} 的字段索引），
 * 拿这几张表的名字去问只会得到「本版本没有这张原版注册表」。所以在这些名字上必须由我们自持一张表，
 * 而不是把原版查询的空结果当成答案。
 *
 * <p><b>语义边界（写在明面上，不假装）</b>：
 * <ol>
 *   <li>{@code get()}/{@code getCodec()} 是真的：上游 {@code ForgeRegistries.GLOBAL_LOOT_MODIFIER_SERIALIZERS}
 *       这类字段返回的可取句柄，缺了它模组只能拿到一个拒绝型 Codec。这里给的是真句柄——空表上的真句柄。
 *       表为空是<b>真实答案</b>：我们还没有「把 forge 自建表灌进延迟注册项」的那一步，所以它此刻没有成员。</li>
 *   <li>{@code register(...)} 立即落进本表（上游同样立即落地），重复键按本仓冲突口径显式拒绝。</li>
 *   <li>{@code getHolder*}/{@code getDelegate*} 一律空：我们这边没有承载它的 {@code MappedRegistry}，
 *       造不出与上游同一身份的 {@code Holder.Reference}。用 {@code Holder.direct} 顶替会让模组的
 *       {@code Reference} 判等与 {@code unwrap()} 分支走错——那是静默错，比缺席更贵。</li>
 *   <li>标签面给一个<b>空表就是空</b>的管理器（与 {@code ForgeTagManager} 对「还没绑定数据包」的回答同一口径），
 *       不给 {@code null}，也不伪造成员。</li>
 * </ol>
 *
 * <p><b>唯一实例</b>：上游这几张表的身份来自 {@code RegistryManager}，模组会拿 {@code get()} 的返回值做
 * {@code ==} 比较或当 Map 键。所以同名永远同一实例（与 {@code ForgeRegistryHandle} 同一条不变式）。
 *
 * <p>宿主侧的落地台账<b>不认</b>这张表：它不在 {@code RegistryBridge} 的索引里，
 * 往这张表里登记的项也不会被记成「已落进原版注册表」。两边各答各的，谁都不假装覆盖对方。
 *
 * @param <T> 注册值类型
 */
public final class StandaloneForgeRegistry<T> implements IForgeRegistry<T> {

    /** 按表名发的唯一实例表。 */
    private static final ConcurrentHashMap<String, StandaloneForgeRegistry<?>> CANONICAL = new ConcurrentHashMap<>();

    private final String registryName;
    private final class_2960 registryId;
    private final class_5321<class_2378<T>> registryKey;
    private final Map<class_2960, T> entries = new LinkedHashMap<>();
    private final List<class_2960> order = new ArrayList<>();
    private final Codec<T> codec;
    private final ITagManager<T> tagManager = new EmptyTagManager();

    private StandaloneForgeRegistry(String registryName) {
        this.registryName = registryName;
        this.registryId = new class_2960(registryName);
        this.registryKey = class_5321.method_29180(this.registryId);
        this.codec = new ForgeRegistryCodec<>(this.registryName, this, this::valueAt, this::indexOf);
    }

    /**
     * 取一张独立注册表；名字形如 {@code forge:global_loot_modifier_serializers}。
     *
     * <p>同名永远同一实例。表里的内容只属于这一次运行（模组登记了什么就是什么），跨运行不复用。
     */
    @SuppressWarnings("unchecked")
    public static <T> StandaloneForgeRegistry<T> of(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        return (StandaloneForgeRegistry<T>) CANONICAL.computeIfAbsent(registryName,
                name -> new StandaloneForgeRegistry<>(name));
    }

    /** 宿主侧的身份入口，与 {@code ForgeRegistry#registryKeyName()} 同名同语义（诊断与台账用）。 */
    public String registryKeyName() {
        return this.registryName;
    }

    @Override
    public void register(String key, T value) {
        Objects.requireNonNull(key, "key");
        if (key.indexOf(':') <= 0 || key.endsWith(":")) {
            throw new IllegalArgumentException("注册名必须是 namespace:path，收到: " + key
                    + "（上游会给无前缀的名字补当前 modid，我们没有「当前模组」这个上下文，所以要求写全）");
        }
        register(new class_2960(key), value);
    }

    @Override
    public void register(class_2960 key, T value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        synchronized (this.entries) {
            if (this.entries.containsKey(key)) {
                throw new IllegalArgumentException("注册项重名：" + this.registryName + " 里 " + key
                        + " 已被占用（本仓冲突口径：显式拒绝，不先到者胜）");
            }
            this.entries.put(key, value);
            this.order.add(key);
        }
    }

    @Override
    public boolean containsKey(class_2960 key) {
        Objects.requireNonNull(key, "key");
        synchronized (this.entries) {
            return this.entries.containsKey(key);
        }
    }

    @Override
    public boolean containsValue(T value) {
        Objects.requireNonNull(value, "value");
        synchronized (this.entries) {
            return this.entries.containsValue(value);
        }
    }

    @Override
    public boolean isEmpty() {
        synchronized (this.entries) {
            return this.entries.isEmpty();
        }
    }

    @Override
    public T getValue(class_2960 key) {
        Objects.requireNonNull(key, "key");
        synchronized (this.entries) {
            return this.entries.get(key);
        }
    }

    @Override
    public class_2960 getKey(T value) {
        Objects.requireNonNull(value, "value");
        synchronized (this.entries) {
            for (Map.Entry<class_2960, T> entry : this.entries.entrySet()) {
                if (entry.getValue() == value) {
                    return entry.getKey();
                }
            }
            return null;
        }
    }

    /** 上游:45——这张表没有「默认项」，给上游「没设默认」时的取值。 */
    @Override
    public class_2960 getDefaultKey() {
        return null;
    }

    @Override
    @SuppressWarnings("unchecked")
    public Optional<class_5321<T>> getResourceKey(T value) {
        return Optional.ofNullable(getKey(value))
                .map(key -> class_5321.method_29179(this.registryKey, key));
    }

    @Override
    public Set<class_2960> getKeys() {
        synchronized (this.entries) {
            return Set.copyOf(this.entries.keySet());
        }
    }

    @Override
    public Collection<T> getValues() {
        synchronized (this.entries) {
            return List.copyOf(this.entries.values());
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public Set<Map.Entry<class_5321<T>, T>> getEntries() {
        Set<Map.Entry<class_5321<T>, T>> entries = new LinkedHashSet<>();
        synchronized (this.entries) {
            for (Map.Entry<class_2960, T> entry : this.entries.entrySet()) {
                entries.add(Map.entry((class_5321<T>) class_5321.method_29179(this.registryKey, entry.getKey()),
                        entry.getValue()));
            }
        }
        return Set.copyOf(entries);
    }

    @Override
    public Iterator<T> iterator() {
        return getValues().iterator();
    }

    @Override
    public Codec<T> getCodec() {
        return this.codec;
    }

    /** 见类文档第 3 条：我们没有承载它的 {@code MappedRegistry}，造不出上游同一身份的 Holder。 */
    @Override
    public Optional<class_6880<T>> getHolder(class_5321<T> key) {
        Objects.requireNonNull(key, "key");
        return Optional.empty();
    }

    /** 同 {@link #getHolder(class_5321)}。 */
    @Override
    public Optional<class_6880<T>> getHolder(class_2960 key) {
        Objects.requireNonNull(key, "key");
        return Optional.empty();
    }

    /** 同 {@link #getHolder(class_5321)}。 */
    @Override
    public Optional<class_6880<T>> getHolder(T value) {
        Objects.requireNonNull(value, "value");
        return Optional.empty();
    }

    /** 同 {@link #getHolder(class_5321)}。 */
    @Override
    public Optional<class_6880.class_6883<T>> getDelegate(class_5321<T> key) {
        return getHolder(key).flatMap(StandaloneForgeRegistry::referenceOrEmpty);
    }

    /** 上游:82 的异常类型与句式。 */
    @Override
    public class_6880.class_6883<T> getDelegateOrThrow(class_5321<T> key) {
        return getDelegate(key).orElseThrow(() -> new IllegalArgumentException(
                "No delegate exists for key " + key));
    }

    /** 同 {@link #getDelegate(class_5321)}。 */
    @Override
    public Optional<class_6880.class_6883<T>> getDelegate(class_2960 key) {
        return getHolder(key).flatMap(StandaloneForgeRegistry::referenceOrEmpty);
    }

    /** 上游:86 的异常类型与句式。 */
    @Override
    public class_6880.class_6883<T> getDelegateOrThrow(class_2960 key) {
        return getDelegate(key).orElseThrow(() -> new IllegalArgumentException(
                "No delegate exists for key " + key));
    }

    /** 同 {@link #getDelegate(class_5321)}。 */
    @Override
    public Optional<class_6880.class_6883<T>> getDelegate(T value) {
        return getHolder(value).flatMap(StandaloneForgeRegistry::referenceOrEmpty);
    }

    /** 上游:90 的异常类型与句式。 */
    @Override
    public class_6880.class_6883<T> getDelegateOrThrow(T value) {
        return getDelegate(value).orElseThrow(() -> new IllegalArgumentException(
                "No delegate exists for value " + value));
    }

    @Override
    @SuppressWarnings("unchecked")
    public <S> S getSlaveMap(class_2960 name, Class<S> type) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(type, "type");
        return null;
    }

    @Override
    public ITagManager<T> tags() {
        return this.tagManager;
    }

    @Override
    public class_5321<?> getRegistryKey() {
        return this.registryKey;
    }

    @Override
    public class_2960 getRegistryName() {
        return this.registryId;
    }

    /** 本次运行的数字 id：按登记顺序（{@code -1} 表示不在表里，与 {@link ForgeRegistry} 同口径）。 */
    public int getID(T value) {
        int index = indexOf(value);
        return index;
    }

    /** 同 {@link #getID(Object)}，入参是标识符。 */
    public int getID(class_2960 key) {
        Objects.requireNonNull(key, "key");
        synchronized (this.entries) {
            return this.order.indexOf(key);
        }
    }

    /** 按数字 id 反查值；没有这一格给 {@code null}。 */
    public T getValue(int id) {
        return valueAt(id);
    }

    /** 按数字 id 反查键；没有这一格给 {@code null}。 */
    @SuppressWarnings("unchecked")
    public class_5321<T> getKey(int id) {
        class_2960 key = keyAt(id);
        return key == null ? null : (class_5321<T>) class_5321.method_29179(this.registryKey, key);
    }

    private int indexOf(T value) {
        class_2960 key = getKey(value);
        return key == null ? -1 : getID(key);
    }

    private T valueAt(int id) {
        synchronized (this.entries) {
            return id < 0 || id >= this.order.size() ? null : this.entries.get(this.order.get(id));
        }
    }

    private class_2960 keyAt(int id) {
        synchronized (this.entries) {
            return id < 0 || id >= this.order.size() ? null : this.order.get(id);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> Optional<class_6880.class_6883<T>> referenceOrEmpty(class_6880<T> holder) {
        return holder instanceof class_6880.class_6883<?> reference
                ? Optional.of((class_6880.class_6883<T>) reference)
                : Optional.empty();
    }

    @Override
    public String toString() {
        return "StandaloneForgeRegistry[" + this.registryName + "]";
    }

    /**
     * 「空表就是空」的标签管理器：没有数据包绑定过任何标签。
     *
     * <p>为什么不是 {@code null}：上游 {@code tags()} 的 null 只表示「这张表不支持标签、也没有包装注册表」，
     * 而这边的真实状态是「支持标签、此刻一条也没有」。两者对模组的含义不同，用 null 表达会把前者冒充成后者。
     */
    private final class EmptyTagManager implements ITagManager<T> {

        @Override
        public ITag<T> getTag(class_6862<T> tagKey) {
            Objects.requireNonNull(tagKey, "tagKey");
            return new EmptyTag(tagKey);
        }

        @Override
        public Optional<IReverseTag<T>> getReverseTag(T value) {
            Objects.requireNonNull(value, "value");
            return containsValue(value) ? Optional.of(new EmptyReverseTag()) : Optional.empty();
        }

        @Override
        public boolean isKnownTagName(class_6862<T> tagKey) {
            Objects.requireNonNull(tagKey, "tagKey");
            return false;
        }

        @Override
        public Stream<ITag<T>> stream() {
            return Stream.empty();
        }

        @Override
        public Stream<class_6862<T>> getTagNames() {
            return Stream.empty();
        }

        /** {@code ITagManager} 上游就 extends {@code Iterable<ITag<V>>}：没有标签时是空迭代器。 */
        @Override
        public Iterator<ITag<T>> iterator() {
            return List.<ITag<T>>of().iterator();
        }

        @Override
        public class_6862<T> createTagKey(class_2960 location) {
            Objects.requireNonNull(location, "location");
            return class_6862.method_40092(StandaloneForgeRegistry.this.registryKey, location);
        }

        @Override
        public class_6862<T> createOptionalTagKey(class_2960 location, Set<? extends Supplier<T>> defaults) {
            Objects.requireNonNull(defaults, "defaults");
            return createTagKey(location);
        }

        /**
         * 上游把默认成员挂到 {@code RegisterEvent} 上，绑定发生在数据包装载那一刻。
         *
         * <p>我们没有那一步，所以这里<b>不装作挂上去了</b>：只记一条能力缺口（点名表名与条数），
         * 让启动摘要里能读到「哪些可选标签的默认值没有生效」。静默接受等于告诉模组「已经生效」。
         */
        @Override
        public void addOptionalTagDefaults(class_6862<T> tagKey, Set<? extends Supplier<T>> defaults) {
            Objects.requireNonNull(tagKey, "tagKey");
            Objects.requireNonNull(defaults, "defaults");
            dev.unimute.host.RegistryBridge.deferredOptionalTags(
                    StandaloneForgeRegistry.this.registryName, 1, defaults.size());
        }
    }

    private static final class EmptyTag<V> implements ITag<V> {

        private final class_6862<V> key;

        private EmptyTag(class_6862<V> key) {
            this.key = key;
        }

        @Override
        public class_6862<V> getKey() {
            return this.key;
        }

        @Override
        public Stream<V> stream() {
            return Stream.empty();
        }

        @Override
        public boolean isEmpty() {
            return true;
        }

        @Override
        public int size() {
            return 0;
        }

        @Override
        public boolean contains(V value) {
            return false;
        }

        @Override
        public Optional<V> getRandomElement(net.minecraft.class_5819 random) {
            Objects.requireNonNull(random, "random");
            return Optional.empty();
        }

        /** 没绑定过：{@code false} 是真实状态，不是「绑定了但为空」。 */
        @Override
        public boolean isBound() {
            return false;
        }

        @Override
        public Iterator<V> iterator() {
            return List.<V>of().iterator();
        }
    }

    private static final class EmptyReverseTag<V> implements IReverseTag<V> {

        @Override
        public Stream<class_6862<V>> getTagKeys() {
            return Stream.empty();
        }

        @Override
        public boolean containsTag(class_6862<V> tagKey) {
            Objects.requireNonNull(tagKey, "tagKey");
            return false;
        }
    }
}
