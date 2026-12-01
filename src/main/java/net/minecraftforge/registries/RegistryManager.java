package net.minecraftforge.registries;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;

/**
 * 注册表阶段管理器（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.registries.RegistryManager}）。
 *
 * <p><b>只声明、不实现</b>（主导者 2026-11-30 裁定）。存在的唯一理由是：{@link IForgeRegistry} 的六个回调
 * 嵌套接口（{@code AddCallback}/{@code ClearCallback}/{@code CreateCallback}/{@code ValidateCallback}/
 * {@code BakeCallback}/{@code MissingFactory}）的形参里带着这个类型，没有它那六个接口一个都声明不出来。
 *
 * <p>上游的 {@code RegistryManager} 是一台真正的注册表引擎（{@code ForgeRegistry} 的持有者、快照、同步包生成）。
 * 我们不为六个回调去实现这套引擎——所以本类的**每个取值方法都抛** {@link UnsupportedOperationException}，
 * 不返回 {@code null}、不返回空表：一个空表会让模组把「我们没有引擎」当成「这张表里什么都没有」。
 *
 * <p><b>已声明</b>：三个阶段常量 {@link #ACTIVE}/{@link #VANILLA}/{@link #FROZEN}、
 * {@code RegistryManager(String name)}、{@link #getName()}、{@link #getRegistry(class_2960)}、
 * {@link #getName(IForgeRegistry)}、{@link #updateLegacyName(class_2960)}、{@link #clean()}。
 *
 * <p><b>未声明</b>（形参/返回值是上游另外几个我们没有的类型）：
 * {@code getRegistry(ResourceKey)}、{@code getRegistry(ResourceLocation, RegistryManager)}（返回 {@code ForgeRegistry}）、
 * {@code takeSnapshot(boolean)}（{@code Map<ResourceLocation, Snapshot>}）、
 * {@code generateRegistryPackets(boolean)}（{@code HandshakeMessages.S2CRegistry}）——这三个的返回类型
 * 本树没有对应类。其余公开成员（含 {@code getRegistry} 两个重载、{@code getVanillaRegistryKeys}、
 * {@code getRegistryNamesForSyncToClient}、{@code postNewRegistryEvent}）都已声明并在调用时抛。
 * 调用它们会得到 {@code NoSuchMethodError}（明确），而不是一个编造的结果。
 *
 * <p><b>{@code getRegistry} 两个重载现在有真路径</b>（主导者 2026-11-30 批）：查阶段内「表名 → 表」的登记处，
 * 查到返回**同一个实例**，查不到抛且说清阶段名与登记了哪些表。登记由宿主的 {@link #putRegistry} 完成
 * （<b>非上游成员</b>，上游由引擎自己登记）。
 */
public class RegistryManager {

    /** 当前生效阶段：模组注册时用这一个（上游同）。 */
    public static final RegistryManager ACTIVE = new RegistryManager("ACTIVE");

    /** 原版阶段。 */
    public static final RegistryManager VANILLA = new RegistryManager("VANILLA");

    /** 冻结阶段（注册结束之后）。 */
    public static final RegistryManager FROZEN = new RegistryManager("FROZEN");

    private final String name;

    /**
     * 阶段内「表名 → 表」的登记处。
     *
     * <p>上游这张表由 {@code ForgeRegistry} 引擎自己维护；我们没有引擎，所以它由宿主的注册路径灌进来
     * （L5 侧往 {@link #putRegistry} 放实例）。**查不到就抛，不返回 {@code null}**——
     * 一个 {@code null} 会让模组把「这张表没有」与「我们没有这张表」当成同一件事。
     */
    private final Map<String, ForgeRegistry<?>> registries = new HashMap<>();

    /** 建一个命名阶段。上游允许任意名字；阶段语义由调用方按名字约定。 */
    public RegistryManager(String name) {
        this.name = name;
    }

    /**
     * 宿主的登记入口（<b>非上游成员</b>）：把一张已经建好的表挂到这个阶段。
     *
     * <p>上游由引擎在 {@code NewRegistryEvent} 之后自己登记；我们没有那台引擎，所以这一步显式交出去。
     * 同一张表名重复登记时抛 {@link IllegalStateException}——注册项冲突按冲突处理，不做先到者胜。
     *
     * @return 传进来的这一张，便于调用点串联
     */
    public <V> ForgeRegistry<V> putRegistry(ForgeRegistry<V> registry) {
        String key = registry.getRegistryName().toString();
        ForgeRegistry<?> existing = registries.putIfAbsent(key, registry);
        if (existing != null && existing != registry) {
            throw new IllegalStateException("RegistryManager#" + name + " 里表名 " + key
                    + " 已被另一张表占用（两个不同实例用同一个表名）");
        }
        return registry;
    }

    /** 阶段名（{@code ACTIVE}/{@code VANILLA}/{@code FROZEN}）。 */
    public String getName() {
        return name;
    }

    /**
     * 取出某张注册表的引擎实例。
     *
     * @throws UnsupportedOperationException 本仓没有注册表引擎（见类注释）
     */
    @SuppressWarnings("unchecked")
    public <V> ForgeRegistry<V> getRegistry(class_2960 key) {
        ForgeRegistry<?> found = registries.get(key.toString());
        if (found == null) {
            throw new IllegalStateException("RegistryManager#" + name + " 里没有表 " + key
                    + "（这个阶段登记了 " + registries.size() + " 张表：" + registries.keySet() + "）");
        }
        return (ForgeRegistry<V>) found;
    }

    /**
     * 上游 {@code getRegistry(ResourceKey)}：按注册表键取引擎实例。
     *
     * @throws UnsupportedOperationException 本仓没有注册表引擎（见类注释）
     */
    public <V> ForgeRegistry<V> getRegistry(class_5321<? extends class_2378<V>> key) {
        return getRegistry(key.method_29177());
    }

    /**
     * 上游 {@code getRegistry(ResourceLocation, RegistryManager)}：跨阶段取同一张表。
     *
     * @throws UnsupportedOperationException 同上
     */
    public <V> ForgeRegistry<V> getRegistry(class_2960 key, RegistryManager other) {
        ForgeRegistry<?> found = registries.get(key.toString());
        if (found != null) {
            return cast(found);
        }
        return other.getRegistry(key);
    }

    @SuppressWarnings("unchecked")
    private static <V> ForgeRegistry<V> cast(ForgeRegistry<?> registry) {
        return (ForgeRegistry<V>) registry;
    }

    /**
     * 上游 {@code getVanillaRegistryKeys()}：原版注册表键的全集，上游在启动时由引擎填。
     *
     * @throws UnsupportedOperationException 同上（空集合会被读成「原版没有注册表」，比抛更糟）
     */
    public Set<class_2960> getVanillaRegistryKeys() {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name
                        + ".getVanillaRegistryKeys() —— 没有引擎就没有这份清单");
    }

    /**
     * 上游 {@code getRegistryNamesForSyncToClient()}：需要同步给客户端的表名。
     *
     * @throws UnsupportedOperationException 同上
     */
    public List<class_2960> getRegistryNamesForSyncToClient() {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name
                        + ".getRegistryNamesForSyncToClient() —— 没有引擎就没有同步清单");
    }

    /**
     * 上游 {@code postNewRegistryEvent()}。
     *
     * @throws UnsupportedOperationException 同上
     */
    public void postNewRegistryEvent() {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name
                        + ".postNewRegistryEvent() —— 新表事件由引擎派发，我们没有引擎");
    }

    /**
     * 上游 {@code takeSnapshot(boolean)}：把本阶段的表打成一份 {@code Map<ResourceLocation, Snapshot>}。
     *
     * <p>{@code Snapshot} 现在是 {@link ForgeRegistry.Snapshot}（本仓已声明该嵌套类），所以方法可以按上游
     * 描述符声明；内容仍要靠引擎生成，故抛。
     */
    public Map<class_2960, ForgeRegistry.Snapshot> takeSnapshot(boolean allowMissing) {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name
                        + ".takeSnapshot(" + allowMissing + ") —— 快照要靠引擎生成，宿主尚未实现");
    }

    /**
     * 上游 {@code generateRegistryPackets(boolean)}：生成同步包
     * （元素类型是 {@code HandshakeMessages.S2CRegistry}，本树没有那个类型）。
     *
     * <p>描述符上只出现 {@code List}（泛型被擦除），所以这里按 {@code List<Object>} 声明、调用即抛——
     * 模组按 {@code ()Ljava/util/List;} 链接能对上，拿到的是一次明确的失败而不是编造的空包。
     */
    public List<Object> generateRegistryPackets(boolean isDummy) {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name
                        + ".generateRegistryPackets(" + isDummy + ") —— 同步包引擎未实现");
    }

    /**
     * 反查一张表的名字。
     *
     * @throws UnsupportedOperationException 同上
     */
    public <V> class_2960 getName(IForgeRegistry<V> registry) {
        for (Map.Entry<String, ForgeRegistry<?>> e : registries.entrySet()) {
            if (e.getValue() == registry) {
                return new class_2960(e.getKey());
            }
        }
        throw new IllegalStateException("RegistryManager#" + name + " 里没有这张表（按实例身份比对）："
                + registry);
    }

    /**
     * 把旧的表名换成新名字（上游为 1.13 之后的改名做兼容）。
     *
     * @throws UnsupportedOperationException 同上
     */
    public class_2960 updateLegacyName(class_2960 legacyName) {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name + ".updateLegacyName(" + legacyName
                        + ") —— 没有引擎就没有改名表；原样返回 legacyName 会让调用方以为改过了");
    }

    /** 清空这个阶段（上游在重载时调用）：把登记的表全部摘掉。 */
    public void clean() {
        registries.clear();
    }
}
