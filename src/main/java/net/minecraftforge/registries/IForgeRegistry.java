package net.minecraftforge.registries;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6880;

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
 * {@code getDelegate*}:80-85、{@code getSlaveMap}:95，以及四个回调接口 {@code AddCallback}:102、
 * {@code ClearCallback}:112、{@code CreateCallback}:121、{@code ValidateCallback}:130、{@code BakeCallback}:139、
 * {@code MissingFactory}:145。不声明意味着调用这些成员的模组在**链接期**拿到
 * {@code NoSuchMethodError}，而不是拿到一个编出来的假值——假值会让模组继续跑到别的分支上去崩，
 * 崩溃点离真相更远。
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

    // ---- 上游的 default 成员：Holder / delegate / slaveMap ----
    //
    // 这 10 条在上游是 default 实现（不是 abstract），所以「按 abstract 方法做 diff」会整批漏掉——
    // 我第一版差分就是这么漏的。它们要回答的是「这张表给某个值/某个 id 的 Holder 句柄」。
    //
    // 我们现在没有这条查询：拿 Holder.direct(value) 顶替是**另一个对象**，模组对它做判等、
    // unwrap() 的分支都会走错——那是本仓已经否过一次的静默错。所以这一批按 B 栏声明即抛，
    // 消息与台账都带 SHIM_MEMBER_UNIMPLEMENTED 并点名缺的是「Holder 查询」。
    // 等注册桥的 Holder 入口接上（RegistryBridge 里已有 Holder 相关路径），这批再从 B 升 A。

    default Optional<class_6880<V>> getHolder(class_5321<V> key) {
        return holderUnavailable("IForgeRegistry#getHolder(ResourceKey)", key);
    }

    default Optional<class_6880<V>> getHolder(class_2960 key) {
        return holderUnavailable("IForgeRegistry#getHolder(ResourceLocation)", key);
    }

    default Optional<class_6880<V>> getHolder(V value) {
        return holderUnavailable("IForgeRegistry#getHolder(V)", value);
    }

    default Optional<class_6880$class_6883<V>> getDelegate(class_5321<V> key) {
        return delegateUnavailable("IForgeRegistry#getDelegate(ResourceKey)", key);
    }

    default Optional<class_6880$class_6883<V>> getDelegate(class_2960 key) {
        return delegateUnavailable("IForgeRegistry#getDelegate(ResourceLocation)", key);
    }

    default Optional<class_6880$class_6883<V>> getDelegate(V value) {
        return delegateUnavailable("IForgeRegistry#getDelegate(V)", value);
    }

    default class_6880$class_6883<V> getDelegateOrThrow(class_5321<V> key) {
        return delegateUnavailable("IForgeRegistry#getDelegateOrThrow(ResourceKey)", key)
                .orElseThrow(() -> holderRefusal("IForgeRegistry#getDelegateOrThrow(ResourceKey)", key));
    }

    default class_6880$class_6883<V> getDelegateOrThrow(class_2960 key) {
        return delegateUnavailable("IForgeRegistry#getDelegateOrThrow(ResourceLocation)", key)
                .orElseThrow(() -> holderRefusal("IForgeRegistry#getDelegateOrThrow(ResourceLocation)", key));
    }

    default class_6880$class_6883<V> getDelegateOrThrow(V value) {
        return delegateUnavailable("IForgeRegistry#getDelegateOrThrow(V)", value)
                .orElseThrow(() -> holderRefusal("IForgeRegistry#getDelegateOrThrow(V)", value));
    }

    /**
     * Forge 内部的「从属表」（{@code getSlaveMap}）。上游只在几个内部注册表上用，模组侧极少调；
     * 我们没有任何从属表，因此声明即抛而不是给空——空表会让调用方以为「有这张表、只是没内容」。
     */
    default <T> T getSlaveMap(class_2960 id, Class<T> type) {
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented(
                "forge", "IForgeRegistry#getSlaveMap(ResourceLocation, Class)", "从属表（slave map）");
        throw new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " IForgeRegistry.getSlaveMap 需要一个从属表，我们没有；id=" + id + " type=" + type
                        + "。给一张空表会让调用方以为「表在、只是空」");
    }

    private static <V> Optional<class_6880<V>> holderUnavailable(String member, Object subject) {
        throw holderRefusal(member, subject);
    }

    private static <V> Optional<class_6880$class_6883<V>> delegateUnavailable(String member, Object subject) {
        throw holderRefusal(member, subject);
    }

    private static UnsupportedOperationException holderRefusal(String member, Object subject) {
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented("forge", member, "Holder 查询");
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " " + member + " 需要从原版注册表取 Holder 句柄，我们还没有这条查询；subject=" + subject
                        + "。用 Holder.direct 顶替是另一个对象，会让模组的判等与 unwrap 走错分支，因此不顶替");
    }

}
