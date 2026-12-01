package net.minecraftforge.registries.tags;

import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.class_2960;
import net.minecraft.class_6862;

/**
 * 一张 Forge 注册表的标签管理面（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.registries.tags.ITagManager}，上游源码
 * {@code MCForge-1.20.1/src/main/java/net/minecraftforge/registries/tags/ITagManager.java}）。
 *
 * <p>为什么由我们提供：真实 Forge 制品会写 {@code ForgeRegistries.BLOCKS.tags().getTag(...)}，
 * 这个类型出现在模组字节码的描述符与方法调用里，所以运行期必须有它（唯一主导原则：上游 jar 不进运行期）。
 *
 * <p><b>语义按上游</b>（逐条对上游 javadoc）：
 * <ul>
 *   <li>{@link #getTag}: 同一个键在同一个管理器实例上永远给出同一个 {@link ITag} 实例（上游的保证，
 *       模组会把它存起来）；标签没绑定时给一个空标签，而不是 null。</li>
 *   <li>{@link #isKnownTagName}: 只回答「有没有这个标签」，**不创建**。</li>
 *   <li>{@link #stream}/{@link #getTagNames}: 全部标签（已绑定与未绑定都算）。</li>
 *   <li>{@link #createTagKey}/{@link #createOptionalTagKey}/{@link #addOptionalTagDefaults}:
 *       键由我们按这张表的注册表键构造；默认值只是「数据包没给这个标签时用它」，不是假数据。</li>
 * </ul>
 *
 * <p><b>数据来自哪儿</b>：这一次运行的原版注册表（{@code class_2378}）——标签由数据包绑定，
 * 绑定之前上游也是空。实现类是 {@code dev.unimute.host.shims.ForgeTagManager}。
 *
 * @param <V> 注册值类型
 */
public interface ITagManager<V> extends Iterable<ITag<V>> {

    /** 查一个标签；这个键没有标签时**不抛**，给一个空标签（上游 {@code @NotNull} 的语义）。 */
    ITag<V> getTag(class_6862<V> name);

    /** 一个值落在哪些标签里；这个值不在本表时给 {@code Optional.empty()}（上游语义）。 */
    Optional<IReverseTag<V>> getReverseTag(V value);

    /** 这个标签名在本表里存在吗（已绑定或已知但未绑定）。**不创建**标签。 */
    boolean isKnownTagName(class_6862<V> name);

    /** 全部标签（已绑定与未绑定）。 */
    Stream<ITag<V>> stream();

    /** 全部标签键（已绑定与未绑定）。 */
    Stream<class_6862<V>> getTagNames();

    /** 按标识符构造本表的标签键。 */
    class_6862<V> createTagKey(class_2960 location);

    /** 构造一个带默认值的标签键：数据包没给这个标签时用默认值。 */
    class_6862<V> createOptionalTagKey(class_2960 location, java.util.Set<? extends java.util.function.Supplier<V>> defaults);

    /** 给一个已有标签键加默认值（数据包没给时用它）。 */
    void addOptionalTagDefaults(class_6862<V> name, java.util.Set<? extends java.util.function.Supplier<V>> defaults);
}
