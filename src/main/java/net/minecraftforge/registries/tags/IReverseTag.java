package net.minecraftforge.registries.tags;

import java.util.stream.Stream;
import net.minecraft.class_6862;

/**
 * 「这个值落在哪些标签里」（对标 Forge 1.20.1 / 47.4.x 的
 * {@code net.minecraftforge.registries.tags.IReverseTag}，上游源码
 * {@code MCForge-1.20.1/src/main/java/net/minecraftforge/registries/tags/IReverseTag.java}）。
 *
 * <p>上游 javadoc 明说：这个对象不保证与注册值同寿命，模组应当每次从 {@link ITagManager#getReverseTag}
 * 现取一个。所以实现按「查询当次的绑定状态」算，不缓存跨数据包重载的结果。
 *
 * <p><b>与上游的一处已知差异</b>：上游让 {@code Holder} 的实现类顺带实现本接口，模组可以直接把
 * {@code Holder} 强转成 {@code IReverseTag}。原版 {@code class_6880} 的字节码不是我们能改的（那不在我们的
 * 写权限里，也不是垫片），所以这条强转在我们这里会 {@code ClassCastException}。模组要走本接口，
 * 得从 {@link ITagManager#getReverseTag} 取——这是上游也在鼓励的写法。
 *
 * @param <V> 注册值类型
 */
public interface IReverseTag<V> {

    /** 这个值所在全部标签的键。 */
    Stream<class_6862<V>> getTagKeys();

    /** 这个值在这个标签里吗。 */
    boolean containsTag(class_6862<V> key);

    /** 与 {@link #containsTag(class_6862)} 同一判据，只是入参是标签对象（上游的 default 实现）。 */
    default boolean containsTag(ITag<V> tag) {
        return containsTag(tag.getKey());
    }
}
