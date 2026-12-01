package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import dev.unimute.host.shims.ForgeRegistryHandle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.class_2960;
import net.minecraft.class_5321;

/**
 * 注册表管理器（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.registries.RegistryManager}）。
 *
 * <p>模组问「这张表的 Forge 句柄是哪一个」就走这里：
 * {@code RegistryManager.ACTIVE.getRegistry(ForgeRegistries.Keys.ITEMS)}。上游返回的是
 * {@link ForgeRegistry}（具体类，不是接口），所以这里的返回值类型必须与上游一致——否则模组链接期
 * {@code NoSuchMethodError}，而报错指向一个它明明写过的方法。
 *
 * <h2>实例从哪来：宿主建表时放进来</h2>
 *
 * <p>上游在装填期由 {@code NewRegistryEvent} / {@code RegistryBuilder} 造表并登记。我们的表由宿主建：
 * {@code ForgeRegistries} 的静态字段在类初始化时逐张建句柄（{@link ForgeRegistryHandle#of}，同一名字
 * 同一实例），建完立刻 {@link #putRegistry(String, ForgeRegistry)} 放进 {@link #ACTIVE}。
 * 所以「{@code ForgeRegistries.ITEMS} 拿到的对象」与「{@code getRegistry(...)} 拿到的对象」是同一个——
 * 模组拿它做身份比较、当 Map 键都成立。
 *
 * <p>查询时若这张表还没登记过（模组先问管理器、后碰 {@code ForgeRegistries} 的顺序），管理器会先把
 * 宿主已经发出去的全部句柄补齐再回答；<b>不为一次查询新造实例</b>——新造一份就是第二个身份。
 *
 * <h2>已实现 / 未实现</h2>
 *
 * <ul>
 *   <li><b>已实现</b>：{@code getName}、{@code getRegistry(ResourceLocation)}、{@code getRegistry(ResourceKey)}、
 *       {@code getName(IForgeRegistry)}、{@code updateLegacyName}、{@code getRegistryNamesForSyncToClient}、
 *       {@code getVanillaRegistryKeys}、{@code clean}，以及宿主侧登记入口 {@code putRegistry}。</li>
 *   <li><b>未实现、因此也不声明</b>：网络同步面（{@code takeSnapshot} / {@code generateRegistryPackets}）——
 *       我们是单机启动器，没有握手通道；给一个空快照等于告诉调用方「同步成功、内容为空」，那比抛更糟。</li>
 *   <li>{@code updateLegacyName}：上游按 legacy 名表一路回溯到现行名。我们没有 legacy 名表，
 *       原样返回入参——那是上游「这条 legacy 名没有登记过」时的取值，不是编的。</li>
 * </ul>
 */
public class RegistryManager {

    /** 本次运行的活动表集（模组最常问的那个）。 */
    public static final RegistryManager ACTIVE = new RegistryManager("ACTIVE");

    /** 原版表集：同一批表，按上游的存在性保留（模组的模版代码会引用它）。 */
    public static final RegistryManager VANILLA = new RegistryManager("VANILLA");

    /** 冻结表集：上游在 {@code FROZEN} 之后拒绝登记；我们还没有冻结阶段，保留同名入口。 */
    public static final RegistryManager FROZEN = new RegistryManager("FROZEN");

    private final String name;

    /** 注册表名 → 表实例。用 {@link LinkedHashMap}：报告与遍历顺序按登记顺序，与哈希无关。 */
    private final Map<class_2960, ForgeRegistry<?>> registries = new LinkedHashMap<>();

    public RegistryManager(String name) {
        this.name = Objects.requireNonNull(name, "name");
    }

    public String getName() {
        return this.name;
    }

    /**
     * 按标识符取一张表；上游在没有这张表时返回 {@code null}。
     *
     * <p>先补一次宿主已经发出去的句柄再回答（见类文档）：补的是**已有实例**，不是新造的。
     */
    @SuppressWarnings("unchecked")
    public <V> ForgeRegistry<V> getRegistry(class_2960 key) {
        Objects.requireNonNull(key, "key");
        ensureIssuedHandlesRegistered();
        return (ForgeRegistry<V>) this.registries.get(key);
    }

    /** 按 {@code ResourceKey} 取表（上游:73）。键的标识符由 {@code ResourceKey#location()} 给。 */
    public <V> ForgeRegistry<V> getRegistry(class_5321<?> key) {
        Objects.requireNonNull(key, "key");
        return getRegistry((class_2960) key.method_29177());
    }

    /** 宿主侧登记入口：建完表之后把它放进来。同一张表重复登记是幂等的（同实例同一格）。 */
    public <V> void putRegistry(String registryName, ForgeRegistry<V> registry) {
        Objects.requireNonNull(registryName, "registryName");
        Objects.requireNonNull(registry, "registry");
        String namespace = registryName.substring(0, separatorOf(registryName));
        String path = registryName.substring(separatorOf(registryName) + 1);
        putRegistry((class_2960) RegistryBridge.identifierOf(namespace, path), registry);
    }

    /** 同上，键已经是标识符。 */
    public <V> void putRegistry(class_2960 key, ForgeRegistry<V> registry) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(registry, "registry");
        this.registries.put(key, registry);
    }

    /** 按 {@code ResourceKey} 登记（上游没有这个重载；宿主侧统一走字符串名那一版）。 */
    public <V> void putRegistry(class_5321<?> key, ForgeRegistry<V> registry) {
        Objects.requireNonNull(key, "key");
        putRegistry((class_2960) key.method_29177(), registry);
    }

    /** 这个表实例登记时用的名字；没登记过给 {@code null}（上游同样是 null）。 */
    public <V> class_2960 getName(IForgeRegistry<V> registry) {
        Objects.requireNonNull(registry, "registry");
        for (Map.Entry<class_2960, ForgeRegistry<?>> entry : this.registries.entrySet()) {
            if (entry.getValue() == registry) {
                return entry.getKey();
            }
        }
        return null;
    }

    /** 见类文档：没有 legacy 名表，原样返回（上游「未登记过」时的取值）。 */
    @SuppressWarnings("unchecked")
    public <V> class_2960 updateLegacyName(class_2960 legacyName) {
        Objects.requireNonNull(legacyName, "legacyName");
        return legacyName;
    }

    /** 需要在客户端同步的表名（上游:204）。我们没有同步通道，但这个名字面保留：它回答的是「哪些表」，不是「同步了没有」。 */
    public static List<class_2960> getRegistryNamesForSyncToClient() {
        ensureIssuedHandlesRegistered();
        return new ArrayList<>(ACTIVE.registries.keySet());
    }

    /** 原版表键集合（上游:211）：本次运行里登记过的全部表名。 */
    public static Set<class_2960> getVanillaRegistryKeys() {
        ensureIssuedHandlesRegistered();
        return Set.copyOf(new TreeSet<>(ACTIVE.registries.keySet()));
    }

    /** 清空（上游:190 给测试用）：下一次运行开始前由宿主调用，避免读到上一次的账面。 */
    public void clean() {
        this.registries.clear();
    }

    /** 宿主已经发出去的句柄补齐进来：只补已有实例（见类文档）。 */
    private static void ensureIssuedHandlesRegistered() {
        for (ForgeRegistryHandle handle : ForgeRegistryHandle.issued()) {
            ACTIVE.putRegistry(handle.registryKeyName(), handle);
        }
    }

    private static int separatorOf(String registryName) {
        int colon = registryName.indexOf(':');
        if (colon <= 0 || colon == registryName.length() - 1) {
            throw new IllegalArgumentException("注册表名必须是 namespace:path，收到: " + registryName);
        }
        return colon;
    }
}
