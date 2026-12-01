package net.minecraftforge.registries.tags;

import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.class_5819;
import net.minecraft.class_6862;

/**
 * 一个标签（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.registries.tags.ITag}，
 * 上游源码 {@code MCForge-1.20.1/src/main/java/net/minecraftforge/registries/tags/ITag.java}）。
 *
 * <p><b>上游语义里最容易被我们做错的一条</b>：标签在数据包绑定之前**永远为空**，
 * 而 {@link #isBound()} 是区分「这个标签真的没有内容」与「它还没被绑定」的唯一入口。
 * 所以实现必须如实回答：没绑定就给 {@code isBound()==false} + 空内容，
 * 不许把「还没绑定」伪装成「绑定过了但没人用」——模组会据此决定要不要在加载后再次查询。
 *
 * @param <V> 注册值类型
 */
public interface ITag<V> extends Iterable<V> {

    /** 这个标签的键。 */
    class_6862<V> getKey();

    /** 标签内容（按表自己的顺序）。 */
    Stream<V> stream();

    /** 内容为空（未绑定的标签同样为空）。 */
    boolean isEmpty();

    /** 内容条数。 */
    int size();

    /** 这个值在不在本标签里。 */
    boolean contains(V value);

    /** 随机取一个元素（上游按 {@code RandomSource} 取；没绑定或空标签时给空）。 */
    Optional<V> getRandomElement(class_5819 random);

    /** 这个标签**被数据包绑定过**吗（包括绑定成空标签）；没绑定时恒为空。 */
    boolean isBound();
}
