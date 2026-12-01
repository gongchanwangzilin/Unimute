package net.minecraftforge.registries.tags;

import java.util.stream.Stream;
import net.minecraft.class_6862;

/**
 * 「某个值出现在哪些标签里」的反查视图（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口）。
 *
 * <p>上游只有三个成员，其中 {@code containsTag(ITag)} 是默认方法且**直接委托**给
 * {@code containsTag(tag.getKey())}——照抄这条委托，别在这里另写一套判据。
 */
public interface IReverseTag<V> {

    Stream<class_6862<V>> getTagKeys();

    boolean containsTag(class_6862<V> tagKey);

    default boolean containsTag(ITag<V> tag) {
        return containsTag(tag.getKey());
    }
}
