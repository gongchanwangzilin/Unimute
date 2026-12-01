package net.minecraftforge.registries.tags;

import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.class_5819;
import net.minecraft.class_6862;

/**
 * 一个已绑定的标签（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.registries.tags.ITag}）。
 *
 * <p>语义要点（上游同）：这不是「标签键」，而是**键 + 此刻绑到它上面的那一批值**。
 * 所以 {@code getKey()} 给键，{@code stream()} 给当前成员，{@code isBound()} 回答「数据包有没有真的装到它」——
 * 没绑定的标签是合法状态（模组声明了标签但数据包还没到），此时 {@code size()==0} 不代表「这个标签没有成员」。
 *
 * <p>本接口由我们声明、由宿主的标签管理器实现；我们还没有那个实现，所以它现在只是让模组能编译、能链接的形状。
 *
 * @param <V> 标签成员类型（{@code Item}、{@code Block} …）
 */
public interface ITag<V> extends Iterable<V> {

    /** 这个标签的键。 */
    class_6862<V> getKey();

    /** 当前绑定到该标签的全部值。 */
    Stream<V> stream();

    /** 当前绑定集合是否为空。注意：未绑定的标签这里也返回 {@code true}，用 {@link #isBound()} 区分。 */
    boolean isEmpty();

    /** 当前绑定的成员数。 */
    int size();

    /** 某个值是否在这个标签里。 */
    boolean contains(V value);

    /** 在成员里按给定随机源取一个；空标签返回 {@link Optional#empty()}（上游同）。 */
    Optional<V> getRandomElement(class_5819 random);

    /** 这个标签是否已经真的绑定到数据（数据包有没有装载它）。 */
    boolean isBound();
}
