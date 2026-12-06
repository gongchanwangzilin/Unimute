package net.fabricmc.fabric.api.resource;

/**
 * 上游 {@code fabric-resource-loader-v0 0.92.2}（Minecraft 1.20.1）的 {@code ResourcePackActivationType}。
 *
 * <h2>对齐情况</h2>
 *
 * <p>三个枚举常量与一个方法，逐字取自 {@code javap -p -s}：{@code NORMAL}、{@code DEFAULT_ENABLED}、
 * {@code ALWAYS_ENABLED}，以及 {@code isEnabledByDefault() -> boolean}。常量声明顺序与上游一致
 * （{@code values()} 的次序是公开行为：模组会按 {@code ordinal} 比较）。
 *
 * <h2>行为</h2>
 *
 * <p>{@code isEnabledByDefault()} 的回答按上游字节码重写：{@code DEFAULT_ENABLED} 与
 * {@code ALWAYS_ENABLED} 为真，{@code NORMAL} 为假。「默认启用」与「总是启用」的区别不在这个方法里——
 * 前者玩家可以关掉，后者不能；那一条由资源包列表的执行方兑现，不在枚举里编码。
 *
 * <h2>与上游的差异</h2>
 *
 * <ul>
 *   <li>无。</li>
 * </ul>
 */
public enum ResourcePackActivationType {

    /** 不默认启用，玩家要自己打开。 */
    NORMAL,

    /** 默认启用，玩家可以关掉。 */
    DEFAULT_ENABLED,

    /** 总是启用，玩家关不掉。 */
    ALWAYS_ENABLED;

    /** 这个激活类型是否默认启用。 */
    public boolean isEnabledByDefault() {
        return this == DEFAULT_ENABLED || this == ALWAYS_ENABLED;
    }
}
