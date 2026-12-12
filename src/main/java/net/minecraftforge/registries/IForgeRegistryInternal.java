package net.minecraftforge.registries;

import net.minecraft.class_2960;

/**
 * 装填期才能用的那张表面（对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.registries.IForgeRegistryInternal}，成员按 {@code javap -p -s} 抄）。
 *
 * upstream: Forge 47.4.28 {@code net.minecraftforge.registries.IForgeRegistryInternal}
 *
 * <p>上游的装填器（{@code RegistryBuilder#create} 造出来的那份 {@code ForgeRegistry}）实现这个接口，
 * 装填回调（{@code AddCallback} 一族）收到的也是它。三个成员都是「装填期动作」：
 * {@code setSlaveMap} 往从属槽里塞对象（例如方块状态 id 映射）、
 * {@code register(int, ResourceLocation, V)} 带显式数字 id 登记、
 * {@code getValue(int)} 按数字 id 反查。
 *
 * <p><b>我们的实现</b>：{@link ForgeRegistry} 直接实现本接口。三个成员都是真的——
 * {@code setSlaveMap} 写进这张表的从属槽（于是 {@code getSlaveMap} 能读回来）、
 * {@code register(int, …)} 先固定这个键的数字 id 再走登记路径、{@code getValue(int)} 是本表已有的查询。
 *
 * <p><b>与上游的一处差异</b>：上游的数字 id 来自装填期分配的 {@code IdMappingEvent}，我们的 id 是
 * 本次运行内按首次问答顺序发的（见 {@link ForgeRegistry} 类文档），所以 {@code register(int, …)} 固定下来的
 * 那个数字是<b>我们这次运行里</b>的 id，不与上游数值一致。
 *
 * <p><b>没声明的成员</b>：无（上游这个接口只有这三条）。
 *
 * @param <V> 注册值类型
 */
public interface IForgeRegistryInternal<V> extends IForgeRegistry<V> {

    /** 向这张表的从属槽里放一个对象（上游装填期用来挂包装注册表、id 映射这类旁路数据）。 */
    void setSlaveMap(class_2960 name, Object obj);

    /** 带显式数字 id 登记一个值（上游装填期用；见类文档里「我们的 id」那段）。 */
    void register(int id, class_2960 key, V value);

    /** 按数字 id 反查值；没有这一格给 {@code null}（与 {@link ForgeRegistry#getValue(int)} 同一实现）。 */
    V getValue(int id);
}
