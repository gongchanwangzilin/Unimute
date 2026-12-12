package net.minecraftforge.forgespi.language;

import java.util.List;
import java.util.Optional;

/**
 * 模组自己的配置视图（Forge 1.20.1 的 {@code net.minecraftforge.forgespi.language.IConfigurable}，
 * forgespi 7.0.1，interface，两个成员）。
 *
 * <p>上游原文：{@code Optional<Object> getConfigElement(String... path)}、
 * {@code List<Object> getConfigList(String... path)}。
 *
 * <p>本宿主今天只声明类型、不给实现：我们的配置面还没有 build 出可查询的 TOML 树
 * （{@code ModConfig} 只记类型与文件名）。谁 {@code IModInfo#getConfig()} 拿到实例再调这两个方法，
 * 会得到 {@code NoSuchMethodError}——在 {@code IConfigurable} 上缺成员，而不是在 {@code IModInfo} 上缺成员，
 * 读日志的人仍然能一眼看出是我们的配置面没做。
 */
public interface IConfigurable {

    /** 按路径取一个配置元素；路径不存在时上游返回 {@code Optional.empty()}。 */
    Optional<Object> getConfigElement(String... path);

    /** 按路径取一串配置元素。 */
    List<Object> getConfigList(String... path);
}
