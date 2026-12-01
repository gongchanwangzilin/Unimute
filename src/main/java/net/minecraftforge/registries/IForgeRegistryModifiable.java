package net.minecraftforge.registries;

import net.minecraft.class_2960;

/**
 * 「可增删的注册表」视图（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.registries.IForgeRegistryModifiable}）。
 *
 * <p>上游用于数据包与热重载：拿到这个视图的一方可以真的摘掉注册项。
 * {@link ForgeRegistry} 已经实现了三个成员里的两个（{@code remove}/{@code isLocked}），
 * {@code clear} 也在——所以它可以直接 {@code implements} 本接口，不需要另做一套。
 */
public interface IForgeRegistryModifiable<V> extends IForgeRegistry<V> {

    /** 清空整张表（上游在数据包重载时调）。 */
    void clear();

    /** 按键摘掉一项；摘到了返回被摘掉的值，本来就没有返回 {@code null}。 */
    V remove(class_2960 key);

    /** 这张表是否已上锁。 */
    boolean isLocked();
}
