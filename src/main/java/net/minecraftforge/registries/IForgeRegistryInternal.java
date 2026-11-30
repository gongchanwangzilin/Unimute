package net.minecraftforge.registries;

import net.minecraft.class_2960;

/**
 * 注册表内部的写入口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.registries.IForgeRegistryInternal}）。
 *
 * <p>上游只有三个成员，全部按上游声明：{@code setSlaveMap}、按数值 id 的 {@code register(int, ResourceLocation, V)}、
 * 按数值 id 的 {@code getValue(int)}。它是 {@link IForgeRegistry} 的子接口，六个回调嵌套接口的形参类型就是它。
 *
 * <p><b>本仓不提供实现类</b>：上游的实现是 {@code ForgeRegistry}（注册表引擎），我们没有、也不打算实现一套引擎
 * （主导者 2026-11-30 裁定：只为让回调可声明，不为这六个回调去实现注册表）。因此这个接口存在，
 * 但不会有实例流到模组手里；调用方拿到的是 {@code null} 而不是一个假实现。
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
