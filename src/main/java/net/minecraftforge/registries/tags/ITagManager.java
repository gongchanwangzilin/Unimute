package net.minecraftforge.registries.tags;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.class_2960;
import net.minecraft.class_6862;

/**
 * 某个注册表的标签管理面（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口，
 * 八个成员与 {@code Iterable} 父接口按 {@code javap -p} 抄）。
 *
 * <p>注意两个 {@code create} 的区别：{@link #createTagKey} 要求标签**真的存在于数据包**里
 * （不存在时上游返回的是一个「未知」键，查询会得到 {@code null} 标签），
 * {@link #createOptionalTagKey} 则允许缺席并登记一组默认成员。模组用后者声明「可以没有的标签」，
 * 把两者合成一个会让可选标签在缺席时变成硬失败。
 *
 * <p>全部声明为抽象方法：实现归注册表侧（我们的 {@code ITagManager} 实例还没落地）。
 */
public interface ITagManager<V> extends Iterable<ITag<V>> {

    /** 按键取标签；键不存在时给 {@code null}（上游同 —— 调用方按可空写）。 */
    ITag<V> getTag(class_6862<V> tagKey);

    Optional<IReverseTag<V>> getReverseTag(V value);

    boolean isKnownTagName(class_6862<V> tagKey);

    Stream<ITag<V>> stream();

    Stream<class_6862<V>> getTagNames();

    class_6862<V> createTagKey(class_2960 location);

    class_6862<V> createOptionalTagKey(class_2960 location, Set<? extends Supplier<V>> defaults);

    void addOptionalTagDefaults(class_6862<V> tagKey, Set<? extends Supplier<V>> defaults);
}
