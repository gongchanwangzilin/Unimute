package dev.unimute.host.shims;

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
import net.minecraftforge.registries.IForgeRegistry;

/**
 * 一张注册表的句柄：{@code ForgeRegistries.ITEMS} 这类静态字段拿到的就是它。
 *
 * <p><b>为什么它是一个「自报名字」的句柄</b>：宿主的落地台账（{@code RegistryBridge}）要问一个注册表实例
 * 「你是哪张表」，然后按这个名字去原版注册表里找。所以这个类有两个身份入口，名字不许混用：
 * <ul>
 *   <li>{@link #registryKeyName()}：**宿主侧**的内部名字（{@code minecraft:item}），返回 {@code String}。
 *       它是 {@code RegistryBridge.REGISTRY_NAME_METHOD} 指向的那个方法——台账按它识别表。</li>
 *   <li>{@link #getRegistryName()}：**上游面**的签名，返回 {@code ResourceLocation}
 *       （上游 {@code IForgeRegistry.java:30}）。两者不能共用一个方法名：模组按上游描述符
 *       {@code ()Lnet/minecraft/resources/ResourceLocation;} 链接，而我们内部要的是 String，
 *       同名不同返回类型会让模组链接期直接 {@code NoSuchMethodError}。</li>
 * </ul>
 *
 * <p><b>上游语义与我们的边界</b>
 * <ul>
 *   <li>{@code register(String, T)} / {@code register(ResourceLocation, T)}：上游是立即注册。我们把它转成
 *       同一条延迟落地路径（{@code RegistryBridge.deferred}），落地结果逐条进报告——差别只在
 *       「立即 / 随总线」，而我们有总线之前只能走后者。这条差别写在 {@link #register} 上，不藏。</li>
 *   <li>{@code getValue}/{@code getKey}/{@code containsKey}/{@code containsValue}/{@code isEmpty}/
 *       {@code getKeys}/{@code getValues}/{@code getEntries}/{@code getResourceKey}：**真值**，来自这一次运行的
 *       原版注册表（{@code RegistryBridge} 按表自身的注册键定位，与落地共用同一份索引）。
 *       表里没有那一条时按上游语义给 {@code null} / {@code false} / 空集合；表本身缺失或宿主还没挂上则带码抛——
 *       那两种情形下的「空」会把我们的视野缺失算成模组数据缺失。</li>
 *   <li>{@code tags}：真实现（{@link ForgeTagManager}）。标签与标签内容都来自这一次运行的原版注册表
 *       （{@code Registry#getTagNames} / {@code Registry#getTag}），未绑定时给空标签并如实报
 *       {@code isBound()==false}——上游行为相同。</li>
 *   <li>{@code getDefaultKey}：给 {@code null}（上游「没设默认项」时的取值），因为我们不持有那个状态。</li>
 * </ul>
 *
 * <p>查询答不出时（这张表不存在、宿主还没挂上、intermediary 名与这份客户端 jar 对不上）：
 * {@code RegistryBridge} 抛一个**带码**的异常，消息里写着「哪张表、查的哪个键、为什么没有」，
 * 同一次运行里同一组只往缺口台账记一条。不返回空值——那会被模组读成「这个东西不存在」。
 */
public final class ForgeRegistryHandle implements IForgeRegistry<Object> {

    private final String registryName;

    /** 标签管理面：懒建、按句柄缓存（见 {@link #tags()}）。 */
    private net.minecraftforge.registries.tags.ITagManager<Object> tagManager;

    /**
     * 按表名发的唯一实例表：{@code ForgeRegistries.ITEMS}、{@code RegistryManager#getRegistry(...)}
     * 与任何别处问同一张表，必须拿到**同一个对象**。
     *
     * <p>为什么必须同实例：上游 {@code ForgeRegistries.ITEMS == RegistryManager.getRegistry(stage, ITEMS)} 成立，
     * 模组会拿它做身份比较或当 Map 键。每次 new 一个，比较就静默为假——不崩、不报错，模组走错分支，
     * 最后记到模组头上。这也是「同名不是缺席」的同族：同一个东西在两个地方答出两个身份。
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, ForgeRegistryHandle> CANONICAL =
            new java.util.concurrent.ConcurrentHashMap<>();

    private ForgeRegistryHandle(String registryName) {
        this.registryName = Objects.requireNonNull(registryName, "registryName");
    }

    /**
     * 取一张表的句柄；名字形如 {@code minecraft:item}。
     *
     * <p>同一名字永远返回同一实例（见 {@link #CANONICAL}）。实例本身不缓存注册数据：
     * 每次查询都问这一次运行的原版注册表，所以跨运行复用同一个实例不会读到上一次的账面。
     */
    public static ForgeRegistryHandle of(String registryName) {
        Objects.requireNonNull(registryName, "registryName");
        return CANONICAL.computeIfAbsent(registryName, ForgeRegistryHandle::new);
    }

    /**
     * 这张表的键（{@code minecraft:item}），**宿主侧**的内部名字。
     *
     * <p>方法名是契约：{@code RegistryBridge} 按这个名字问注册表实例的身份（{@code REGISTRY_NAME_METHOD}）。
     * 上游面的 {@code getRegistryName()} 是另一个方法，返回 {@code ResourceLocation}。
     */
    public String registryKeyName() {
        return registryName;
    }

    /** 这张表的标签管理器；同一个句柄永远给同一个实例（上游「同一键同一实例」的保证靠它）。 */
    @Override
    public net.minecraftforge.registries.tags.ITagManager<Object> tags() {
        net.minecraftforge.registries.tags.ITagManager<Object> manager = this.tagManager;
        if (manager == null) {
            manager = ForgeTagManager.of(registryName);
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
        return (class_5321<?>) RegistryBridge.registryKeyOf(registryName);
    }

    /**
     * 立即注册一个值。
     *
     * <p>上游在这里直接落进注册表。我们的落地要经过总线时机，所以转成延迟项：
     * {@code key} 是 {@code namespace:path}，供应者就是这个值本身。落地失败会带码进报告
     * （{@code DuplicateKey}/{@code NotBootstrapped} 一类），不会静默丢掉。
     */
    @Override
    public void register(String key, Object value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        RegistryBridge.deferred(namespaceOf(key), pathOf(key), this, () -> value);
    }

    /** 与 {@link #register(String, Object)} 同一条路径，键已经是标识符。 */
    @Override
    public void register(class_2960 key, Object value) {
        Objects.requireNonNull(key, "key");
        register(key.method_12836() + ":" + key.method_12832(), value);
    }

    /**
     * 按标识符查这张表里的值。
     *
     * <p>真值来自**这一次运行的原版注册表**（{@code RegistryBridge.registryByName} 按表自身的注册键定位，
     * 与落地用的是同一份索引）。上游在这里找不到时返回 {@code null}，模组也照此判空——
     * 所以「表里没有这一条」给 {@code null} 是**真实答案**，不是我们的降级；
     * 只有「这张表本身不存在」或「宿主还没挂上」才带码抛，因为那两种情形下的 {@code null}
     * 会被模组读成「这个方块/物品不存在」，把 OUR 的视野缺失算成模组数据缺失。
     */
    @Override
    public Object getValue(class_2960 key) {
        Objects.requireNonNull(key, "key");
        return RegistryBridge.valueOf(registryName, key.method_12836(), key.method_12832()).orElse(null);
    }

    /** 按值反查标识符；值不在这张表里时给 {@code null}（上游同样如此）。缺失的两种情形见 {@link #getValue}。 */
    @Override
    public class_2960 getKey(Object value) {
        Objects.requireNonNull(value, "value");
        return RegistryBridge.keyOf(registryName, value).map(key -> (class_2960) key).orElse(null);
    }

    /** 上游:39——`getValue` 非空即为包含；两条判据不各写一遍，避免「包含但不取值」。 */
    @Override
    public boolean containsKey(class_2960 key) {
        return getValue(key) != null;
    }

    /** 上游:40——`getKey` 非空即为包含。 */
    @Override
    public boolean containsValue(Object value) {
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
     * <p>上游的缺席表示是 {@code getKey} 返回 null，所以这里用 {@link Optional#ofNullable} + {@code map}
     * 表达同一件事，而不是写一个「读到 null 就 return」的空分支：分支一存在，就等于「静默返回默认值」，
     * 那是 SC003 明令要拦的形态（缺省值可能被下游当成「有值」继续走）。
     */
    @Override
    @SuppressWarnings("unchecked")
    public Optional<class_5321<Object>> getResourceKey(Object value) {
        return Optional.ofNullable(getKey(value))
                .map(key -> (class_5321<Object>) RegistryBridge.resourceKeyOf(registryName, key));
    }

    /** 上游:48——全部键，来自同一次读取（与 {@link #getValues()}、{@link #getEntries()} 同一份内容）。 */
    @Override
    public Set<class_2960> getKeys() {
        Set<class_2960> keys = new LinkedHashSet<>();
        for (Map.Entry<?, ?> entry : getEntries()) {
            keys.add((class_2960) ((class_5321<?>) entry.getKey()).method_29177());
        }
        return Set.copyOf(keys);
    }

    /** 上游:49。 */
    @Override
    public Collection<Object> getValues() {
        Collection<Object> values = new java.util.ArrayList<>();
        for (Map.Entry<?, ?> entry : getEntries()) {
            values.add(entry.getValue());
        }
        return java.util.List.copyOf(values);
    }

    /**
     * 上游:50——全部「键 → 值」条目。
     *
     * <p>读的是这张表的 {@code entrySet()}（活视图），随后复制成不可变副本：把活视图交给模组，模组在遍历中
     * 注册新值会抛 {@code ConcurrentModificationException}，而栈顶看起来像模组的问题。
     */
    @Override
    public Set<Map.Entry<class_5321<Object>, Object>> getEntries() {
        Set<Map.Entry<class_5321<Object>, Object>> entries = new LinkedHashSet<>();
        for (Object raw : RegistryBridge.entriesOf(registryName)) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) raw;
            @SuppressWarnings("unchecked")
            class_5321<Object> key = (class_5321<Object>) entry.getKey();
            entries.add(Map.entry(key, entry.getValue()));
        }
        return Set.copyOf(entries);
    }

    /** 上游继承自 {@code Iterable<V>}（上游:27）：模组 {@code for (var e : ForgeRegistries.ITEMS)} 走这里。 */
    @Override
    public Iterator<Object> iterator() {
        return getValues().iterator();
    }

    @Override
    public String toString() {
        return "ForgeRegistry[" + registryName + "]";
    }

    private String namespace() {
        return namespaceOf(registryName);
    }

    private String path() {
        return pathOf(registryName);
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
