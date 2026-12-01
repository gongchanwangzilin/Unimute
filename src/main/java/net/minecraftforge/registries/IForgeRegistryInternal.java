package net.minecraftforge.registries;

import net.minecraft.class_2960;

/**
 * 注册表内部的写入口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.registries.IForgeRegistryInternal}）。
 *
 * <p>上游只有三个成员，全部按上游声明：{@code setSlaveMap}、按数值 id 的 {@code register(int, ResourceLocation, V)}、
 * 按数值 id 的 {@code getValue(int)}。它是 {@link IForgeRegistry} 的子接口，六个回调嵌套接口的形参类型就是它。
 *
 * <p><b>实现落在 {@link ForgeRegistry}</b>：按数值 id 的登记与取值走本仓那张「本次运行内」的 id 表
 * （见 {@code ForgeRegistry} 的类文档），{@code setSlaveMap} 需要引擎的附加数据槽，声明后调用即抛。
 *
 * @param <V> 注册值类型
 */
public interface IForgeRegistryInternal<V> extends IForgeRegistry<V> {

    /** 给这张表挂一个「从属映射」（上游用它缓存 id→值、值→id 之类）。 */
    void setSlaveMap(class_2960 name, Object obj);

    /** 按上游语义以指定数值 id 登记一个值（内部路径，不走命名空间）。 */
    void register(int id, class_2960 key, V value);

    /** 按数值 id 取回值；上游在没有该 id 时返回 {@code null}。 */
    V getValue(int id);
}
