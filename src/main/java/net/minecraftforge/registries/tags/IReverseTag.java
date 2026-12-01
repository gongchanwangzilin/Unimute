package net.minecraftforge.registries.tags;

import java.util.stream.Stream;
import net.minecraft.class_6862;

/**
 * 反查一个注册值属于哪些标签（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.registries.tags.IReverseTag}）。
 *
 * <p>与 {@link ITag} 是两条相反方向的查询：{@code ITag} 由键找成员，本接口由成员找它挂着的全部键。
 * 模组用它做「这个物品属于哪些标签」的判断（配方、燃料、工具类型那一族）。
 *
 * @param <V> 注册值类型
 */
public interface IReverseTag<V> {

    /** 这个值所属的全部标签键。 */
    Stream<class_6862<V>> getTagKeys();

    /** 这个值是否属于某个标签。 */
    boolean containsTag(class_6862<V> key);

    /** 上游的便利重载：按标签对象问，折成它的键再问（默认方法，与上游逐字一致）。 */
    default boolean containsTag(ITag<V> tag) {
        return containsTag(tag.getKey());
    }
}
