package net.minecraftforge.registries;

import com.mojang.serialization.Codec;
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
 * <p><b>已实现（第二批，逐条对上游描述符）</b>：{@code getCodec}:55、{@code getHolder(ResourceKey)}:63、
 * {@code getHolder(ResourceLocation)}:65、{@code getHolder(V)}:67、{@code getDelegate(…)} ×3 与其
 * {@code getDelegateOrThrow(…)} ×3:80-91、{@code getSlaveMap}:95。描述符逐条取自
 * {@code javap -p -s forge-1.20.1-47.4.28-universal.jar}（三个 {@code getHolder} 与三个 {@code getDelegate}
 * 擦除后分别是 {@code (ResourceKey)}/{@code (ResourceLocation)}/{@code (Object)}，彼此不冲突）。
 *
 * <p><b>未实现、因此也不声明</b>：六个回调接口 {@code AddCallback}:102、{@code ClearCallback}:112、
 * {@code CreateCallback}:121、{@code ValidateCallback}:130、{@code BakeCallback}:139、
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
     * 本表的编解码器（上游:55）。
     *
     * <p>上游语义：编码成注册名（{@code namespace:path}）或数字 id（{@code DynamicOps#compressMaps()} 为真时），
     * 解码按同一个键回查本表，查不到是 {@code DataResult.error("Unknown registry key in <表名>: <键>")}，
     * <b>不是</b>异常、也不是 null。实现见 {@code ForgeRegistryCodec}——两个实现类共用同一份判据，
     * 不各写一份（两份必然在某天分叉）。
     */
    Codec<T> getCodec();

    /** 按 {@code ResourceKey} 取这条记录在本表里的 {@code Holder}（上游:63）；条目不在表里给 {@code Optional.empty()}。 */
    Optional<class_6880<T>> getHolder(class_5321<T> key);

    /** 按标识符取 {@code Holder}（上游:65）；条目不在表里给 {@code Optional.empty()}。 */
    Optional<class_6880<T>> getHolder(class_2960 key);

    /** 按值取 {@code Holder}（上游:67）；值不在表里给 {@code Optional.empty()}。 */
    Optional<class_6880<T>> getHolder(T value);

    /** 按 {@code ResourceKey} 取 {@code Holder.Reference}（上游:80）；没有这一条给 {@code Optional.empty()}。 */
    Optional<class_6880.class_6883<T>> getDelegate(class_5321<T> key);

    /**
     * 同 {@link #getDelegate(class_5321)}，但没有就抛（上游:82）。
     *
     * <p>上游抛 {@code IllegalArgumentException("No delegate exists for key %s")}——异常类型与句式都照抄，
     * 因为模组按类型分叉、玩家/作者按句式搜。
     */
    class_6880.class_6883<T> getDelegateOrThrow(class_5321<T> key);

    /** 按标识符取 {@code Holder.Reference}（上游:84）。 */
    Optional<class_6880.class_6883<T>> getDelegate(class_2960 key);

    /** 同 {@link #getDelegate(class_2960)}，但没有就抛（上游:86）。 */
    class_6880.class_6883<T> getDelegateOrThrow(class_2960 key);

    /** 按值取 {@code Holder.Reference}（上游:88）。 */
    Optional<class_6880.class_6883<T>> getDelegate(T value);

    /** 同 {@link #getDelegate(Object)}，但没有就抛（上游:90，句式是 {@code "No delegate exists for value %s"}）。 */
    class_6880.class_6883<T> getDelegateOrThrow(T value);

    /**
     * 上游:95——按名字取这张表挂的「从属映射」（Forge 内部用它挂包装注册表）。
     *
     * <p>上游没有挂过这个名字时返回 {@code null}，我们同样如此；{@code setSlaveMap} 不在接口上
     * （上游它是 {@code ForgeRegistry} 自己的方法），所以这里的表永远是空的——那是上游「没挂」的真实取值。
     */
    <S> S getSlaveMap(class_2960 name, Class<S> type);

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

    /**
     * 上游:102——「这个值刚被加进表」的回调。
     *
     * <p>它由 {@code RegistryBuilder.add(...)} 挂到装填期；我们没有装填期，所以<b>没有任何地方会调它</b>。
     * 声明它是为了让把这些接口写进签名的模组（例如用 {@code RegistryBuilder.add(callback)} 的那类）
     * 能链接——缺了它是 {@code NoClassDefFoundError}，而模组只是想做一次校验。
     *
     * <p>描述符照 {@code javap -p -s}：
     * {@code (IForgeRegistryInternal, RegistryManager, int, ResourceKey, Object, Object)}。
     */
    interface AddCallback<V> {

        void onAdd(IForgeRegistryInternal<V> owner, RegistryManager stage, int id, class_5321<V> key, V obj,
                V oldObj);
    }
}
