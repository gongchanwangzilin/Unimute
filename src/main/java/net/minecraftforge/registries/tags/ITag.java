package net.minecraftforge.registries.tags;

import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.class_5819;
import net.minecraft.class_6862;

/**
 * 一条标签（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名接口，成员逐个按 {@code javap -p} 抄）。
 *
 * <p>七个成员全部声明为抽象方法：**实现由注册表侧提供**（我们的 {@code ForgeRegistries} 那一侧还没实现
 * {@code ITagManager} 的实例），这里不写默认实现——给一个「空标签」的默认值会让模组以为标签真的为空，
 * 那是静默错（模板化种植、矿石判定会全部走 else 分支）。拿不到实例时应当是没有实例，而不是假的空标签。
 */
public interface ITag<V> extends Iterable<V> {

    /** 这条标签的键（{@code namespace:path} + 所属注册表）。 */
    class_6862<V> getKey();

    Stream<V> stream();

    boolean isEmpty();

    int size();

    boolean contains(V value);

    Optional<V> getRandomElement(class_5819 random);

    /** 标签是否已经绑定到注册表内容（未绑定时 {@link #size()} 之类没有意义）。 */
    boolean isBound();
}
