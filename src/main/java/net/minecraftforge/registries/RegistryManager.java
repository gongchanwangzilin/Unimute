package net.minecraftforge.registries;

import net.minecraft.class_2960;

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
 * {@code postNewRegistryEvent()}、{@code takeSnapshot(boolean)}（{@code Map<ResourceLocation, Snapshot>}）、
 * {@code generateRegistryPackets(boolean)}（{@code HandshakeMessages.S2CRegistry}）、
 * {@code getRegistryNamesForSyncToClient()}、{@code getVanillaRegistryKeys()}。
 * 调用它们会得到 {@code NoSuchMethodError}（明确），而不是一个编造的结果。
 */
public class RegistryManager {

    /** 当前生效阶段：模组注册时用这一个（上游同）。 */
    public static final RegistryManager ACTIVE = new RegistryManager("ACTIVE");

    /** 原版阶段。 */
    public static final RegistryManager VANILLA = new RegistryManager("VANILLA");

    /** 冻结阶段（注册结束之后）。 */
    public static final RegistryManager FROZEN = new RegistryManager("FROZEN");

    private final String name;

    /** 建一个命名阶段。上游允许任意名字；阶段语义由调用方按名字约定。 */
    public RegistryManager(String name) {
        this.name = name;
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
    public <V> IForgeRegistry<V> getRegistry(class_2960 key) {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name + ".getRegistry(" + key
                        + ") —— 本仓只声明该类型以便与上游签名对齐，没有注册表引擎；不返回空表冒充「表是空的」");
    }

    /**
     * 反查一张表的名字。
     *
     * @throws UnsupportedOperationException 同上
     */
    public <V> class_2960 getName(IForgeRegistry<V> registry) {
        throw new UnsupportedOperationException(
                "REGISTRY_MANAGER_NOT_IMPLEMENTED: RegistryManager#" + name + ".getName(IForgeRegistry)"
                        + " —— 本仓没有注册表引擎，不返回编造的表名");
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

    /**
     * 清空这个阶段（上游在重载时调用）。
     *
     * <p>这是唯一<b>不抛</b>的方法：我们没有引擎，也就没有可清的东西，空操作在这里是**真的做完了**，
     * 不是「假装做了」。上游对空阶段调用它同样是零效果。
     */
    public void clean() {
        // 无引擎 = 无状态可清；这不是降级，是事实。
    }
}
