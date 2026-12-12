package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraftforge.eventbus.api.IEventBus;

/**
 * Forge 延迟注册器（对标 Forge 1.20.1-47.4.28 的 {@code net.minecraftforge.registries.DeferredRegister}，
 * 公开面以 {@code javap -p -s} 读 {@code forge-1.20.1-47.4.28-universal.jar} 为准）。
 *
 * <p>上游语义分两步，本类严格按这两步实现：
 * <ol>
 *   <li>{@link #register(String, Supplier)} <b>只登记延迟项</b>，不落地；返回的 {@link RegistryObject}
 *       在真正落地之前 {@code isPresent()==false}、{@code get()} 抛 NPE。</li>
 *   <li>{@link #register(IEventBus)} 是落地时刻：上游会在总线收到 {@code RegisterEvent} 时把延迟项塞进真注册表。</li>
 * </ol>
 *
 * <p>我们的事件总线还没接进启动路径，所以第二步<b>不执行</b>、也<b>不装作执行</b>：
 * {@code dev.unimute.host.RegistryBridge} 为它产出一条能力缺口记录并点名 {@code DeferredRegister@<modId>}，
 * 启动摘要里逐条打印。静默 no-op 会让模组以为注册成功，然后在第一次 {@code get()}` 时以 NPE 收场，
 * 而日志里什么都没有——那是我们最贵的失败形态。
 *
 * <p><b>已实现（逐条对上游）</b>：{@code create(IForgeRegistry,String)}、{@code create(ResourceKey,String)}、
 * {@code createOptional(ResourceKey,String)}、{@code register(String,Supplier)}、{@code register(IEventBus)}、
 * {@code getEntries()}、{@code getRegistryKey()}、{@code getRegistryName()}、{@code createTagKey(String)}、
 * {@code createTagKey(ResourceLocation)}、{@code createOptionalTagKey(…) ×2}、{@code addOptionalTagDefaults(…)}。
 *
 * <p><b>未实现，且不伪造</b>：
 * <ol>
 *   <li>{@code create(ResourceLocation,String)} / {@code createOptional(ResourceLocation,String)} 与
 *       {@code makeRegistry(Supplier)}：上游这三条会<b>新建一张注册表</b>（{@code RegistryBuilder}），
 *       我们的注册表集合是固定的，没有动态建表的入口。调用即抛 {@link UnsupportedOperationException}，
 *       理由写在这三处的 javadoc 里——比返回一个假句柄便宜得多。</li>
 *   <li>延迟项本身仍由注册桥落地并单独记账（见 {@code RegistryBridge}），不经事件总线。</li>
 * </ol>
 *
 * @param <T> 注册值类型
 */
public final class DeferredRegister<T> {

    private final IForgeRegistry<T> registry;
    private final class_5321<? extends class_2378<T>> registryKey;
    private final class_2960 registryName;
    private final String namespace;
    private final boolean optionalRegistry;
    private final List<RegistryObject<T>> entries = new ArrayList<>();
    private final Map<class_6862<T>, Set<? extends Supplier<T>>> optionalTagDefaults = new LinkedHashMap<>();

    private DeferredRegister(IForgeRegistry<T> registry, String namespace) {
        this.registry = registry;
        this.registryKey = null;
        this.registryName = null;
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.optionalRegistry = false;
    }

    private DeferredRegister(class_5321<? extends class_2378<T>> registryKey, String namespace, boolean optional) {
        this.registry = null;
        this.registryKey = Objects.requireNonNull(registryKey, "registryKey");
        this.registryName = null;
        this.namespace = Objects.requireNonNull(namespace, "namespace");
        this.optionalRegistry = optional;
    }

    /**
     * 建一个延迟注册器（上游三条 {@code create} 里最常用的一条）。
     *
     * @param registry  目标注册表句柄；上游这里是 {@code ForgeRegistries.ITEMS} 这类实例。我们的
     *                  {@code ForgeRegistries} 提供同名常量，因此这个参数通常非空；为 {@code null} 时
     *                  落地会对不上目标表，注册桥按能力缺口点名，不猜一张表
     * @param namespace 模组的命名空间，{@code register(path)} 拼成 {@code namespace:path}
     */
    public static <B> DeferredRegister<B> create(IForgeRegistry<B> registry, String namespace) {
        return new DeferredRegister<>(registry, namespace);
    }

    /**
     * 按<b>注册表键</b>建延迟注册器：{@code DeferredRegister.create(ForgeRegistries.Keys.ENTITY_DATA_SERIALIZERS, "modid")}。
     *
     * <p>这条是 1.20.1 Forge 制品最常写的一条（上游 {@code create(ResourceKey, String)}，句柄是
     * {@code Lnet/minecraft/resources/ResourceKey;Ljava/lang/String;}）。我们此前的垫片只声明了
     * {@code IForgeRegistry} 那一条，于是女仆这类制品在链接期拿到 {@code MOD_SHIM_MEMBER_ABSENT}。
     *
     * <p>与上游的差别写在推导里：上游据此得到「注册表键 → 真注册表」的句柄；我们把键原样留着
     * （{@link #getRegistryKey()} 直接交回），落地时仍由注册桥按名字找表。
     */
    public static <B> DeferredRegister<B> create(class_5321<? extends class_2378<B>> registryKey, String namespace) {
        return new DeferredRegister<>(registryKey, namespace, false);
    }

    /**
     * 同上，但注册表可以不存在（上游 {@code createOptional}：键指向的表缺席时模组仍能加载）。
     *
     * <p>我们这边「表在不在」由注册桥在落地时判；这里只有 {@code optionalRegistry} 这个事实被记住，
     * 供落地侧决定缺席是拒绝还是跳过。
     */
    public static <B> DeferredRegister<B> createOptional(class_5321<? extends class_2378<B>> registryKey,
            String namespace) {
        return new DeferredRegister<>(registryKey, namespace, true);
    }

    /**
     * <b>未实现</b>：上游这条按注册表标识符<b>新建一张注册表</b>（内部走 {@code RegistryBuilder}）。
     *
     * <p>我们的注册表集合是固定的，没有动态建表的入口；返回一个指向不存在的表的句柄会让模组把
     * 「注册成功」当成事实，然后在第一次 {@code get()} 时炸在别处。所以这里抛，并且理由就在抛出点上。
     */
    public static <B> DeferredRegister<B> create(class_2960 registryName, String namespace) {
        RegistryBridge.shimMemberUnimplemented(namespace, "DeferredRegister#create(ResourceLocation,String)",
                "动态建表（上游走 RegistryBuilder）");
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " DeferredRegister.create(ResourceLocation, String) 会新建一张注册表（上游走 RegistryBuilder）；"
                        + "我们还没有动态建表的能力，因此这条重载不实现。registry=" + registryName
                        + " modid=" + namespace + "。可用的是按 IForgeRegistry 或按 ResourceKey 建的那两条。");
    }

    /** 同 {@link #create(class_2960, String)}：<b>未实现</b>，理由同上。 */
    public static <B> DeferredRegister<B> createOptional(class_2960 registryName, String namespace) {
        RegistryBridge.shimMemberUnimplemented(namespace, "DeferredRegister#createOptional(ResourceLocation,String)",
                "动态建表（上游走 RegistryBuilder）");
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " DeferredRegister.createOptional(ResourceLocation, String) 会新建一张注册表（上游走 RegistryBuilder）；"
                        + "我们还没有动态建表的能力，因此这条重载不实现。registry=" + registryName
                        + " modid=" + namespace);
    }

    /**
     * 登记一条延迟项（不落地）。
     *
     * <p>泛型形态与上游一致（{@code <I extends T> RegistryObject<I>}）：擦除后的描述符与上游同为
     * {@code (Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/minecraftforge/registries/RegistryObject;}，
     * 所以模组字节里那条 {@code methodref} 链接得到。
     *
     * @param path     资源路径，与 {@code namespace} 拼成注册名
     * @param supplier 造注册值的工厂；上游在落地那一刻才调用它，这里同样只在落地时调用
     */
    public <I extends T> RegistryObject<I> register(String path, Supplier<? extends I> supplier) {
        Objects.requireNonNull(path, "path");
        Objects.requireNonNull(supplier, "supplier");
        RegistryObject<I> object = new RegistryObject<>(
                namespace, path, RegistryBridge.deferred(namespace, path, registry, supplier), registryId());
        entries.add(castEntry(object));
        return object;
    }

    /**
     * 这张表的名字（{@code minecraft:item} 这类），给延迟项句柄算 {@code ResourceKey} 用。
     *
     * <p>两条构造路各有一个来源：按 {@code IForgeRegistry} 建的从实例读，按 {@code ResourceKey} 建的从键上读
     * （{@code ResourceKey#registry()}，intermediary {@code method_41185}）。读不出来时给 {@code null}——
     * 句柄那边遇 null 会显式抛（不编一个注册表名），与改动前「句柄不携带注册表身份」的边界一致。
     */
    private String registryId() {
        if (registry != null) {
            class_2960 name = registry.getRegistryName();
            return name == null ? null : name.toString();
        }
        return registryKey == null ? null : registryKey.method_41185().toString();
    }

    /**
     * 内部登记表按 {@code T} 存：一条 {@code DeferredRegister<T>} 的条目类型只可能是 {@code T} 的子型，
     * 这是上游同一个字段的类型，转换不改变任何运行时事实（擦除后都是 {@code RegistryObject}）。
     */
    @SuppressWarnings("unchecked")
    private RegistryObject<T> castEntry(RegistryObject<? extends T> object) {
        return (RegistryObject<T>) object;
    }

    /**
     * 落地时刻：上游把全部延迟项挂到 TOTAL 级的 {@code RegisterEvent} 上。
     *
     * <p>我们的事件总线还没接进启动路径，因此这一路<b>不落地、不静默</b>：登记一条
     * {@code REGISTRY_UNMAPPED} 能力缺口，点名 {@code DeferredRegister@<modId>}，由启动摘要逐条打印。
     *
     * @param eventBus 模组自己的总线（上游取 {@code FMLJavaModLoadingContext.get().getModEventBus()}）
     */
    public void register(IEventBus eventBus) {
        Objects.requireNonNull(eventBus, "eventBus");
        RegistryBridge.deferredToBus(namespace, entries.size());
        if (!optionalTagDefaults.isEmpty()) {
            RegistryBridge.deferredOptionalTags(namespace, optionalTagDefaults.size(), taggedEntries());
        }
    }

    private int taggedEntries() {
        int count = 0;
        for (Set<? extends Supplier<T>> defaults : optionalTagDefaults.values()) {
            count += defaults.size();
        }
        return count;
    }

    /**
     * 这个延迟注册器登记过的全部句柄（上游 {@code Collection<RegistryObject<T>>}）。
     *
     * <p>拿到的句柄在落地之前 {@code isPresent()==false}，与 {@link #register(String, Supplier)} 的返回值是同一批对象——
     * 这里不复制、不重置状态，视图与句柄是同一份事实。
     */
    public Collection<RegistryObject<T>> getEntries() {
        return List.copyOf(entries);
    }

    /** 目标注册表的键；由 {@code IForgeRegistry} 建的那种从表上取，取不到就抛（不编一个键出来）。 */
    public class_5321<? extends class_2378<T>> getRegistryKey() {
        if (registryKey != null) {
            return registryKey;
        }
        class_5321<?> fromRegistry = registry == null ? null : registry.getRegistryKey();
        if (fromRegistry == null) {
            throw new UnsupportedOperationException(
                    "DeferredRegister@" + namespace + " 建的时候既没给注册表键、也没有可用的注册表句柄，"
                            + "算不出 registryKey；上游此时返回表自己的键，我们没有可回答的东西，"
                            + "因此抛而不是给 null");
        }
        @SuppressWarnings("unchecked")
        class_5321<? extends class_2378<T>> cast = (class_5321<? extends class_2378<T>>) fromRegistry;
        return cast;
    }

    /** 目标注册表的标识符；由 {@code IForgeRegistry} 建的那种从表上取。 */
    public class_2960 getRegistryName() {
        if (registry != null) {
            return registry.getRegistryName();
        }
        if (registryKey != null) {
            return registryKeyOf(registryKey);
        }
        throw new UnsupportedOperationException(
                "DeferredRegister@" + namespace + " 没有注册表句柄也没有注册表键，算不出 registryName");
    }

    /**
     * 键上的表名：走原版公开访问器 {@code ResourceKey#registry()}（intermediary {@code method_41185}）。
     *
     * <p>不读字段：{@code acp} 的 {@code registryName}/{@code location} 两个字段都是 {@code private}，
     * 直接读不到（{@code javap -p} 验过），而公开的 {@code method_41185} 正是同一个值的官方出口。
     */
    private static class_2960 registryKeyOf(class_5321<?> key) {
        return key.method_41185();
    }

    /**
     * 一条标签键（上游 {@code createTagKey}）：{@code namespace:path} 落在<b>本注册器目标表</b>的命名空间里。
     *
     * <p>实现是直接调原版工厂 {@code TagKey.create(ResourceKey, ResourceLocation)} —— 不自己拼对象，
     * 否则模组对标签键的判等（{@code isFor}）会与注册表里的键对不上。
     */
    public class_6862<T> createTagKey(String path) {
        Objects.requireNonNull(path, "path");
        return createTagKey(new class_2960(namespace, path));
    }

    /** 同 {@link #createTagKey(String)}，标识符由调用方给（上游允许别的命名空间）。 */
    public class_6862<T> createTagKey(class_2960 id) {
        Objects.requireNonNull(id, "id");
        return class_6862.method_40092(getRegistryKey(), id);
    }

    /** 可选标签键：记下默认成员，落地时若标签缺席则用这批默认值（上游语义）。 */
    public class_6862<T> createOptionalTagKey(String path, Set<? extends Supplier<T>> defaults) {
        return createOptionalTagKey(new class_2960(namespace, path), defaults);
    }

    /** 同 {@link #createOptionalTagKey(String, Set)}，标识符由调用方给。 */
    public class_6862<T> createOptionalTagKey(class_2960 id, Set<? extends Supplier<T>> defaults) {
        class_6862<T> key = createTagKey(id);
        addOptionalTagDefaults(key, defaults);
        return key;
    }

    /**
     * 记下某个标签的默认成员。
     *
     * <p>上游会把它们挂到 {@code RegisterEvent} 上；我们没有那一步，所以这批默认值只能<b>记账</b>——
     * 由 {@link #register(IEventBus)} 连同延迟项一起产出缺口行（{@code tag-defaults=<N>}），不静默丢弃。
     */
    public void addOptionalTagDefaults(class_6862<T> key, Set<? extends Supplier<T>> defaults) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(defaults, "defaults");
        optionalTagDefaults.put(key, Set.copyOf(defaults));
    }

    /** 这个注册器建过的可选标签键（诊断与用例读它；产品侧不据它做决定）。 */
    Collection<class_6862<T>> optionalTagKeys() {
        return List.copyOf(optionalTagDefaults.keySet());
    }

    boolean optionalRegistry() {
        return optionalRegistry;
    }

    @Override
    public String toString() {
        return "DeferredRegister[" + namespace + " entries=" + entries.size()
                + " registry=" + (registry != null ? registry.getRegistryName() : registryKey) + "]";
    }
}
