package net.minecraftforge.registries;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.class_2960;
import net.minecraft.class_5321;

/**
 * Forge 注册表句柄（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.registries.IForgeRegistry}，
 * 上游源码 {@code MCForge-1.20.1/src/main/java/net/minecraftforge/registries/IForgeRegistry.java}）。
 *
 * <p>为什么由我们提供：Forge 模组的类头与调用点里带着这个名字——{@code DeferredRegister.create(ForgeRegistries.ITEMS, MODID)}
 * 的形参就是它，{@code IForgeRegistry.register(String, T)} 是模组直接注册一个值的入口。上游 Forge 的 jar
 * 不进运行期 classpath（唯一主导原则），所以这份类型由宿主实现，只由宿主加载器 define。
 *
 * <p>命名空间：本仓库运行期与编译期统一用 intermediary 命名（见 {@code build.gradle} 的 compileOnly 注释），
 * 因此 {@code ResourceLocation} 写成 {@code net.minecraft.class_2960}、{@code ResourceKey} 写成
 * {@code net.minecraft.class_5321}（mojmap 同名类型，模组字节由转换层投影过来）。
 *
 * <p><b>已实现（逐条对上游行号）</b>：{@code register(String,V)}:36、{@code register(ResourceLocation,V)}:37、
 * {@code containsKey}:39、{@code containsValue}:40、{@code isEmpty}:41、{@code getValue}:43、
 * {@code getKey}:44、{@code getDefaultKey}:45、{@code getResourceKey}:46、{@code getKeys}:48、
 * {@code getValues}:49、{@code getEntries}:50、{@code getRegistryKey}:29、{@code getRegistryName}:30，
 * 以及上游继承的 {@code Iterable<V>}:27（模组 {@code for (var e : ForgeRegistries.ITEMS)} 走的就是它）。
 *
 * <p><b>已实现</b>：{@code tags}:78——返回 {@code net.minecraftforge.registries.tags.ITagManager}，
 * 标签数据来自这一次运行的原版注册表（实现类 {@code dev.unimute.host.shims.ForgeTagManager}）。
 *
 * <p><b>未实现、因此也不声明</b>：{@code getCodec}:55、{@code getHolder*}:63-73、
 * {@code getDelegate*}:80-85、{@code getSlaveMap}:95。不声明意味着调用这些成员的模组在**链接期**拿到
 * {@code NoSuchMethodError}，而不是拿到一个编出来的假值——假值会让模组继续跑到别的分支上去崩，
 * 崩溃点离真相更远。这些成员在具体类 {@link ForgeRegistry} 上有实现（声明并抛，或走 codec/Holder 委托表），
 * 本接口按上游只保留接口里有的那几个。
 *
 * <p><b>六个回调嵌套接口</b>（{@code AddCallback}/{@code ClearCallback}/{@code CreateCallback}/
 * {@code ValidateCallback}/{@code BakeCallback}/{@code MissingFactory}）由两棵树各自声明了一半：本接口保留它们的
 * <b>类型</b>，让模组源码里 {@code IForgeRegistry.AddCallback} 这类写法能编译、能链接；它们的形参类型
 * {@link IForgeRegistryInternal} 一并存在。**有类型不代表回调会被调用**——我们没有注册表引擎，
 * {@code addCallback} 本身不声明，所以回调在链路上是显式失败，不是静默不触发。
 *
 * <p>本接口的实例由谁给出：{@code net.minecraftforge.registries.ForgeRegistries} 的静态字段，
 * 实现类是 {@code dev.unimute.host.shims.ForgeRegistryHandle}；取值一律来自这一次运行的原版注册表，
 * 表不存在或宿主没挂上时带码抛（见实现类）。
 *
 * @param <T> 注册值类型（{@code Item}、{@code Block}、{@code EntityType} …）
 */
public interface IForgeRegistry<T> extends Iterable<T> {

    /**
     * 立刻把一个值注册到这张表（上游语义：立即落地，不像 {@code DeferredRegister} 那样延迟）。
     *
     * <p>上游注释说「无前缀的名字会自动加上当前模组的 modid」——那需要「当前活动模组」这个上下文，
     * 我们还没有，所以这里**要求写成 {@code namespace:path}**，写不出前缀的立刻抛（见实现类）。
     *
     * @param key   资源路径，上游是 {@code namespace:path} 的字符串形态
     * @param value 注册值
     */
    void register(String key, T value);

    /** 与 {@link #register(String, Object)} 同一个落地路径，只是键已经是标识符（上游:37）。 */
    void register(class_2960 key, T value);

    /** 这张表里有没有这个键（上游:39）。 */
    boolean containsKey(class_2960 key);

    /** 这个值在不在本表里（上游:40）。 */
    boolean containsValue(T value);

    /** 本表为空（上游:41）。 */
    boolean isEmpty();

    /** 按标识符查回注册值；上游在没有这条注册时返回 {@code null}（上游:43）。 */
    T getValue(class_2960 key);

    /** 反查注册值的标识符；上游在没有这条注册时返回 {@code null}（上游:44）。 */
    class_2960 getKey(T value);

    /**
     * 这张表的「默认键」（上游:45）。
     *
     * <p>上游只在特定表（例如 {@code minecraft:dimension_type}）上设了默认项；我们的句柄不持有这个状态，
     * 因此一律给 {@code null}——那是上游「没设默认」时的取值，不是编的。
     */
    class_2960 getDefaultKey();

    /** 值的 {@code ResourceKey}（上游:46）；值不在本表时给 {@code Optional.empty()}，上游同样如此。 */
    Optional<class_5321<T>> getResourceKey(T value);

    /** 本表全部键（上游:48）。 */
    Set<class_2960> getKeys();

    /** 本表全部值（上游:49）。 */
    Collection<T> getValues();

    /** 本表全部「键 → 值」条目（上游:50）。 */
    Set<Map.Entry<class_5321<T>, T>> getEntries();

    /**
     * 这张表的标签管理面（上游:78）。
     *
     * <p>上游在这里可能返回 {@code null}——只有「这张表不支持标签、也没有包装注册表」时才是 null。
     * 我们不去猜哪几张表支持标签：真实运行里标签集合来自原版注册表自身（{@code Registry#getTagNames}），
     * 所以实现**总是**给一个管理器；没有标签时它回答「没有标签」，而不是让模组拿到 null 再去 NPE。
     */
    net.minecraftforge.registries.tags.ITagManager<T> tags();

    /** 本表自身的注册表键，例如 {@code minecraft:item} 那个 {@code ResourceKey}（上游:29）。 */
    class_5321<?> getRegistryKey();

    /** 本表的注册表名，上游返回 {@code ResourceLocation}（上游:30）。 */
    class_2960 getRegistryName();

    // ---- 上游的回调嵌套接口（六个，签名与上游逐字一致）----
    // 上游在 addCallback 时把它们挂到引擎上；我们没有引擎（见 RegistryManager 的类注释），
    // 所以这里只提供**类型**，让模组源码里的 `IForgeRegistry.AddCallback` 这类写法能编译、能链接。
    // 注意：光有类型不代表回调会被调用——addCallback 本身不声明，所以这一点在链路上是显式失败。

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
