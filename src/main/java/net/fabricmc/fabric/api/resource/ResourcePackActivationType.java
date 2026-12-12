package net.fabricmc.fabric.api.resource;

/**
 * 上游 {@code fabric-resource-loader-v0 0.11.10+1802ada577}（Minecraft 1.20.1）的
 * {@code ResourcePackActivationType}。
 *
 * <p><b>依据</b>：{@code fabric-resource-loader-v0-0.11.10+1802ada577.jar} 的 {@code javap -p -s} 与
 * {@code javap -p -c}：三个常量（{@code NORMAL}、{@code DEFAULT_ENABLED}、{@code ALWAYS_ENABLED}），
 * 无字段，{@code isEnabledByDefault()} 的字节码是「等于 {@code DEFAULT_ENABLED} 或等于 {@code ALWAYS_ENABLED}」。
 *
 * <p><b>为什么这个类必须存在</b>：{@link ResourceManagerHelper} 的四个
 * {@code registerBuiltinResourcePack} 重载把这个枚举写进描述符
 * （{@code Lnet/fabricmc/fabric/api/resource/ResourcePackActivationType;}）；
 * 缺它那四条签名声明不出来，模组调用点也链接不过。
 *
 * <p><b>对齐情况</b>：三个常量与一个方法全部实现，无未实现成员。枚举常量顺序照上游字节码的
 * {@code $values}（{@code NORMAL, DEFAULT_ENABLED, ALWAYS_ENABLED}）——顺序有后果：{@code values()}
 * 与 {@code ordinal()} 会被模组按序读。
 */
public enum ResourcePackActivationType {

    /** 默认关闭，玩家要在资源包列表里自己打开（上游 {@code NORMAL}）。 */
    NORMAL,
    /** 默认打开，玩家可以关掉（上游 {@code DEFAULT_ENABLED}）。 */
    DEFAULT_ENABLED,
    /** 强制打开，玩家关不掉（上游 {@code ALWAYS_ENABLED}）。 */
    ALWAYS_ENABLED;

    /** 是否默认启用：{@code DEFAULT_ENABLED} 或 {@code ALWAYS_ENABLED}（上游字节码原样）。 */
    public boolean isEnabledByDefault() {
        return this == DEFAULT_ENABLED || this == ALWAYS_ENABLED;
    }
}
