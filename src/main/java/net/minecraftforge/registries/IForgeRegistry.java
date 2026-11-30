package net.minecraftforge.registries;

import net.minecraft.class_2960;
import net.minecraft.class_5321;

/**
 * Forge 注册表句柄（对标 Forge 1.20.1 的 {@code net.minecraftforge.registries.IForgeRegistry}）。
 *
 * <p>为什么由我们提供：Forge 模组的类头与调用点里带着这个名字——{@code DeferredRegister.create(ForgeRegistries.ITEMS, MODID)}
 * 的形参就是它，{@code IForgeRegistry.register(String, T)} 是模组直接注册一个值的入口。上游 Forge 的 jar
 * 不进运行期 classpath（唯一主导原则），所以这份类型由宿主实现，只由宿主加载器 define。
 *
 * <p>命名空间：本仓库运行期与编译期统一用 intermediary 命名（见 {@code build.gradle} 的 compileOnly 注释），
 * 因此 {@code getValue}/{@code getKey} 的形参/返回值写的是 {@code net.minecraft.class_2960}
 * （mojmap 的 {@code net.minecraft.resources.ResourceLocation} 同一形态，模组字节由转换层投影过来）。
 *
 * <p>已实现：{@link #register(String, Object)}、{@link #getValue(Object)}、{@link #getKey(Object)} 三个签名。
 * 未实现：上游的 {@code getKeys}、{@code getEntries}、{@code containsKey}、{@code getSlaveMap}、
 * {@code addCallback}、{@code getRegistrySuperType} 等成员——本接口不声明它们，因此调用上游这些成员的模组
 * 会在链接期拿到 {@code NoSuchMethodError} 而不是一个假的返回值。
 *
 * <p>本接口的实例由谁给出：上游是 {@code ForgeRegistries.ITEMS} 这类静态字段。我们还没提供
 * {@code ForgeRegistries}，因此当前没有任何实现类的实例会流到模组手里；垫片实现类一旦拿到实例，
 * 落地由 {@code dev.unimute.host.RegistryBridge} 记录并按缺口或落地逐条报出。
 *
 * @param <T> 注册值类型（{@code Item}、{@code Block}、{@code EntityType} …）
 */
public interface IForgeRegistry<T> {

    /**
     * 立刻把一个值注册到这张表（上游语义：立即落地，不像 {@code DeferredRegister} 那样延迟）。
     *
     * @param key  资源路径，上游是 {@code namespace:path} 的字符串形态
     * @param value 注册值
     */
    void register(String key, T value);

    /** 按标识符查回注册值；上游在没有这条注册时返回 {@code null}。 */
    T getValue(class_2960 key);

    /** 反查注册值的标识符；上游在没有这条注册时返回 {@code null}。 */
    class_2960 getKey(T value);

    /**
     * 这张注册表的标识符（例如 {@code minecraft:item}）。
     *
     * <p><b>与上游描述符不同</b>：上游是 {@code ResourceLocation getRegistryName()}，这里返回 {@code String}，
     * 因为仓库里既有的表句柄 {@code dev.unimute.host.shims.ForgeRegistryHandle} 就是这么实现的，
     * 而那条路径不归本线程改。差别只在「谁调用它、用什么类型接」，不影响 {@link RegistryObject} 用它拼键。
     * 这一条记为已知边界：真要有模组按 {@code ()Lnet/minecraft/class_2960;} 链接，会得到
     * {@code NoSuchMethodError}（明确失败），而不是一个错的表名。
     */
    String getRegistryName();

    // ---- 上游的回调嵌套接口（六个，签名与上游逐字一致）----
    // 上游在 addCallback 时把它们挂到引擎上；我们没有引擎（见 RegistryManager 的类注释），
    // 所以这里只提供**类型**，让模组源码里的 `IForgeRegistry.AddCallback` 这类写法能编译、能链接。
    // 注意：光有类型不代表回调会被调用——这一点在 RegistryManager 与 addCallback 缺席时已经是显式失败。

    /** 值被加入表时触发（上游 {@code AddCallback}）。 */
    @FunctionalInterface
    interface AddCallback<V> {
        void onAdd(IForgeRegistryInternal<V> owner, RegistryManager stage, int id, class_5321<V> key, V obj, V oldObj);
    }

    /** 表被清空时触发（上游 {@code ClearCallback}）。 */
    @FunctionalInterface
    interface ClearCallback<V> {
        void onClear(IForgeRegistryInternal<V> owner, RegistryManager stage);
    }

    /** 表实例被创建时触发（上游 {@code CreateCallback}，用来填从属映射）。 */
    @FunctionalInterface
    interface CreateCallback<V> {
        void onCreate(IForgeRegistryInternal<V> owner, RegistryManager stage);
    }

    /** 表内容校验时触发（上游 {@code ValidateCallback}）。 */
    @FunctionalInterface
    interface ValidateCallback<V> {
        void onValidate(IForgeRegistryInternal<V> owner, RegistryManager stage, int id, class_2960 key, V obj);
    }

    /** 表处理完成时触发（上游 {@code BakeCallback}，用来算状态 id 表）。 */
    @FunctionalInterface
    interface BakeCallback<V> {
        void onBake(IForgeRegistryInternal<V> owner, RegistryManager stage);
    }

    /** 缺项工厂（上游 {@code MissingFactory}）：{@code isNetwork} 表示这次缺项来自网络同步。 */
    @FunctionalInterface
    interface MissingFactory<V> {
        V createMissing(class_2960 key, boolean isNetwork);
    }
}
