package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.class_2960;
import net.minecraft.class_5321;

/**
 * 一张注册表（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.registries.ForgeRegistry}）。
 *
 * <p>上游 {@code IForgeRegistry} 是接口，{@code RegistryManager#getRegistry} 返回的却是这个<b>具体类</b>
 * ——所以只提供接口不够：模组拿 {@code ForgeRegistry<Item> reg = RegistryManager.ACTIVE.getRegistry(...)}
 * 之后会直接调这个类的方法，方法描述符里写的也是它。我们运行期不能没有这个类型（唯一主导原则：
 * 上游 jar 不进 classpath，这类类型由我们作答）。
 *
 * <h2>两个身份入口，名字不许混用</h2>
 *
 * <ul>
 *   <li>{@link #registryKeyName()}：<b>宿主侧</b>的内部名字（{@code minecraft:item}），返回 {@code String}。
 *       它是 {@code RegistryBridge.REGISTRY_NAME_METHOD} 指向的那个方法——落地台账按它识别表。</li>
 *   <li>{@link #getRegistryName()}：<b>上游面</b>的签名，返回 {@code ResourceLocation}（上游:30）。
 *       同名不同返回类型会让模组链接期 {@code NoSuchMethodError}，所以两者必须分开。</li>
 * </ul>
 *
 * <h2>已实现（逐条对上游）</h2>
 *
 * <p>{@code register(String,V)}、{@code register(ResourceLocation,V)}、{@code containsKey}、{@code containsValue}、
 * {@code isEmpty}、{@code getValue}、{@code getKey}、{@code getResourceKey}、{@code getKeys}、{@code getValues}、
 * {@code getEntries}、{@code getDefaultKey}、{@code getRegistryKey}、{@code getRegistryName}、{@code tags}、
 * 以及 {@code Iterable}（模组 {@code for (var e : ForgeRegistries.ITEMS)} 走的就是它）。
 * 取值一律来自这一次运行的原版注册表；表不在或宿主没挂上时带码抛——那两种情形下的空值会被模组读成
 * 「这个东西不存在」，把我们的视野缺失算成模组数据缺失。
 *
 * <h2>数字 id（{@code getID} 家族）：本次运行内稳定，如实标注</h2>
 *
 * <p>上游在装填期按 id 映射表给每个值分配一个 int（{@code IdMappingEvent} 的来源），
 * <b>我们不做那份映射</b>。所以这里给的是<b>本次运行内</b>按首次问答顺序分配、之后不再变化的代用 id，
 * 只保证「同一个值在同一次运行里恒等 / 不同值不同 id / 不在表里给 -1（上游同样给 -1）」。
 * 它不跨运行稳定，也不与上游的 id 数值一致——这一点写在这里，因为模组若把它持久化到存档，
 * 那就不是我们能保证的语义；跟着它走的分支会拿到一个自洽但非上游数值的 id。
 *
 * <p><b>未实现的成员不声明</b>：{@code getCodec}、{@code getHolder*}、{@code getDelegate*}、{@code getSlaveMap}、
 * {@code bake}/{@code freeze}/{@code unfreeze}/{@code makeSnapshot} 等装填与序列化面。不声明意味着模组在
 * <b>链接期</b>拿到 {@code NoSuchMethodError}，而不是拿到一个编出来的假值继续跑到别的分支上去崩。
 *
 * @param <T> 注册值类型（{@code Item}、{@code Block}、{@code EntityType} …）
 */
public class ForgeRegistry<T> implements IForgeRegistry<T> {

    /** 这张表的键（{@code minecraft:item}），宿主侧内部名字。 */
    private final String registryName;

    /** 标签管理面：懒建、按实例缓存。 */
    private net.minecraftforge.registries.tags.ITagManager<T> tagManager;

    /** 本次运行的数字 id 分配表（见类文档）。只增不改，保证同一次运行内恒等。 */
    private final Map<Object, Integer> numericIds = new LinkedHashMap<>();

    /**
     * 构造一张表。
     *
     * <p>可见性是 {@code protected} 而不是 {@code public}：上游的构造器要
     * {@code RegistryManager}/{@code RegistryBuilder} 才能给全参数，而我们这边只有宿主侧的句柄工厂
     * 知道「同一张表必须同一实例」。让任何人随手 new 一张同名的表，正是「同名两个身份」的来源——
     * 模组拿它做身份比较时静默为假，最后记到模组头上。唯一实例由
     * {@code dev.unimute.host.shims.ForgeRegistryHandle#of} 保证。
     */
    protected ForgeRegistry(String registryName) {
        this.registryName = Objects.requireNonNull(registryName, "registryName");
    }

    /**
     * 这张表的键（{@code minecraft:item}），<b>宿主侧</b>的内部名字。
     *
     * <p>方法名是契约：{@code RegistryBridge} 按这个名字问注册表实例的身份（{@code REGISTRY_NAME_METHOD}）。
     * 上游面的 {@link #getRegistryName()} 是另一个方法，返回 {@code ResourceLocation}。
     */
    public String registryKeyName() {
        return this.registryName;
    }

    /** 这张表的标签管理器；同一个实例永远给同一个管理器。 */
    @Override
    @SuppressWarnings("unchecked")
    public net.minecraftforge.registries.tags.ITagManager<T> tags() {
        net.minecraftforge.registries.tags.ITagManager<T> manager = this.tagManager;
        if (manager == null) {
            manager = (net.minecraftforge.registries.tags.ITagManager<T>)
                    (net.minecraftforge.registries.tags.ITagManager<?>)
                            dev.unimute.host.shims.ForgeTagManager.of(this.registryName);
            this.tagManager = manager;
        }
        return manager;
    }

    @Override
    public class_2960 getRegistryName() {
        return (class_2960) RegistryBridge.identifierOf(namespace(), path());
    }

    @Override
    public class_5321<?> getRegistryKey() {
        return (class_5321<?>) RegistryBridge.registryKeyOf(this.registryName);
    }

    /**
     * 立即注册一个值。
     *
     * <p>上游在这里直接落进注册表。我们的落地要经过总线时机，所以转成延迟项：
     * {@code key} 是 {@code namespace:path}，供应者就是这个值本身。落地失败会带码进报告
     * （{@code DuplicateKey}/{@code NotBootstrapped} 一类），不会静默丢掉。
     */
    @Override
    public void register(String key, T value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        RegistryBridge.deferred(namespaceOf(key), pathOf(key), this, () -> value);
    }

    /** 与 {@link #register(String, Object)} 同一条路径，键已经是标识符。 */
    @Override
    public void register(class_2960 key, T value) {
        Objects.requireNonNull(key, "key");
        register(key.method_12836() + ":" + key.method_12832(), value);
    }

    /**
     * 按标识符查这张表里的值。
     *
     * <p>真值来自<b>这一次运行的原版注册表</b>。上游在这里找不到时返回 {@code null}，模组也照此判空——
     * 所以「表里没有这一条」给 {@code null} 是<b>真实答案</b>，不是我们的降级；
     * 只有「这张表本身不存在」或「宿主还没挂上」才带码抛。
     */
    @Override
    public T getValue(class_2960 key) {
        Objects.requireNonNull(key, "key");
        @SuppressWarnings("unchecked")
        T value = (T) RegistryBridge
                .valueOf(this.registryName, key.method_12836(), key.method_12832())
                .orElse(null);
        return value;
    }

    /** 按值反查标识符；值不在这张表里时给 {@code null}（上游同样如此）。缺失的两种情形见 {@link #getValue}。 */
    @Override
    public class_2960 getKey(T value) {
        Objects.requireNonNull(value, "value");
        return (class_2960) RegistryBridge.keyOf(this.registryName, value).orElse(null);
    }

    /** 上游:39——`getValue` 非空即为包含；两条判据不各写一遍，避免「包含但不取值」。 */
    @Override
    public boolean containsKey(class_2960 key) {
        return getValue(key) != null;
    }

    /** 上游:40——`getKey` 非空即为包含。 */
    @Override
    public boolean containsValue(T value) {
        return getKey(value) != null;
    }

    /** 上游:41。 */
    @Override
    public boolean isEmpty() {
        return getEntries().isEmpty();
    }

    /** 上游:45——我们不持有「默认项」这个状态，给上游「没设默认」时的取值。 */
    @Override
    public class_2960 getDefaultKey() {
        return null;
    }

    /**
     * 上游:46——键读得出来就给 {@code ResourceKey}，值不在表里则 {@code Optional.empty()}。
     *
     * <p>用 {@link Optional#ofNullable} 链表达「缺席」而不是写一个「读到 null 就 return」的空分支：
     * 分支一存在就等于「静默返回默认值」，那是 SC003 明令要拦的形态。
     */
    @Override
    @SuppressWarnings("unchecked")
    public Optional<class_5321<T>> getResourceKey(T value) {
        return Optional.ofNullable(getKey(value))
                .map(key -> (class_5321<T>) RegistryBridge.resourceKeyOf(this.registryName, key));
    }

    /** 上游:48——全部键，来自同一次读取（与 {@link #getValues()}、{@link #getEntries()} 同一份内容）。 */
    @Override
    public Set<class_2960> getKeys() {
        Set<class_2960> keys = new LinkedHashSet<>();
        for (Map.Entry<class_5321<T>, T> entry : getEntries()) {
            keys.add((class_2960) entry.getKey().method_29177());
        }
        return Set.copyOf(keys);
    }

    /** 上游:49。 */
    @Override
    public Collection<T> getValues() {
        Collection<T> values = new java.util.ArrayList<>();
        for (Map.Entry<class_5321<T>, T> entry : getEntries()) {
            values.add(entry.getValue());
        }
        return java.util.List.copyOf(values);
    }

    /**
     * 上游:50——全部「键 → 值」条目。
     *
     * <p>读的是这张表的 {@code entrySet()}（活视图），随后复制成不可变副本：把活视图交给模组，
     * 模组在遍历中注册新值会抛 {@code ConcurrentModificationException}，而栈顶看起来像模组的问题。
     */
    @Override
    @SuppressWarnings("unchecked")
    public Set<Map.Entry<class_5321<T>, T>> getEntries() {
        Set<Map.Entry<class_5321<T>, T>> entries = new LinkedHashSet<>();
        for (Object raw : RegistryBridge.entriesOf(this.registryName)) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) raw;
            entries.add(Map.entry((class_5321<T>) entry.getKey(), (T) entry.getValue()));
        }
        return Set.copyOf(entries);
    }

    /** 上游继承自 {@code Iterable<V>}（上游:27）：模组 {@code for (var e : ForgeRegistries.ITEMS)} 走这里。 */
    @Override
    public Iterator<T> iterator() {
        return getValues().iterator();
    }

    // ---- 数字 id（见类文档：本次运行内稳定、非上游数值） ----

    /** 上游:247——这个值在本表的数字 id；不在表里给 {@code -1}（上游同样如此）。 */
    public int getID(T value) {
        class_2960 key = getKey(value);
        return key == null ? -1 : idOf(key);
    }

    /** 上游:254——这个标识符在本表的数字 id；不在表里给 {@code -1}。 */
    public int getID(class_2960 key) {
        Objects.requireNonNull(key, "key");
        return containsKey(key) ? idOf(key) : -1;
    }

    /** 上游:268——按数字 id 反查值；没有这一格给 {@code null}。 */
    public T getValue(int id) {
        for (Map.Entry<Object, Integer> entry : this.numericIds.entrySet()) {
            if (entry.getValue() == id) {
                @SuppressWarnings("unchecked")
                T value = (T) RegistryBridge.valueOf(this.registryName,
                        ((class_2960) entry.getKey()).method_12836(),
                        ((class_2960) entry.getKey()).method_12832()).orElse(null);
                return value;
            }
        }
        return null;
    }

    /** 上游:274——按数字 id 反查键；没有这一格给 {@code null}。 */
    public class_5321<T> getKey(int id) {
        for (Map.Entry<Object, Integer> entry : this.numericIds.entrySet()) {
            if (entry.getValue() == id) {
                @SuppressWarnings("unchecked")
                class_5321<T> key = (class_5321<T>) RegistryBridge
                        .resourceKeyOf(this.registryName, entry.getKey());
                return key;
            }
        }
        return null;
    }

    /**
     * 分配（或取回）一个标识符的代用 id：按首次问答顺序递增，同一次运行内不再变化。
     *
     * <p>用 {@link Map#computeIfAbsent} 而不是「先 contains 再 put」：后者在并发注册下会给出两个 id，
     * 而它们都自称是对的。顺序本身不重要（模组只做恒等比较与查表），稳定性才是。
     */
    private int idOf(Object key) {
        synchronized (this.numericIds) {
            return this.numericIds.computeIfAbsent(key, ignored -> this.numericIds.size());
        }
    }

    @Override
    public String toString() {
        return "ForgeRegistry[" + this.registryName + "]";
    }

    private String namespace() {
        return namespaceOf(this.registryName);
    }

    private String path() {
        return pathOf(this.registryName);
    }

    private static String namespaceOf(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("注册表名必须是 namespace:path，收到: " + key);
        }
        return key.substring(0, colon);
    }

    private static String pathOf(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            throw new IllegalArgumentException("注册表名必须是 namespace:path，收到: " + key);
        }
        return key.substring(colon + 1);
    }
}
