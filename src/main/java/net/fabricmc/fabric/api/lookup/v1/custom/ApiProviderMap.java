package net.fabricmc.fabric.api.lookup.v1.custom;

import net.fabricmc.fabric.impl.lookup.custom.ApiProviderHashMap;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的 {@code ApiProviderMap}。
 *
 * <p><b>依据</b>：{@code fabric-api-lookup-api-v1-1.6.36+1802ada577.jar} 的 {@code javap -p -s}：
 * {@code interface}、一个 {@code static create()}、两个抽象成员 {@code get}/{@code putIfAbsent}。
 *
 * <h2>对齐情况：全部成员实现</h2>
 *
 * <p>{@code create()} 返回 {@link ApiProviderHashMap}——上游同一个形态：读不加锁（{@code volatile} 快照），
 * 写拷一份新表再换上去。查找在游戏里是每帧路径，用 {@code ConcurrentHashMap} 也能用，
 * 但上游的读路径是无同步块的一次 volatile 读，这里保持同一形态。
 */
public interface ApiProviderMap<K, V> {

    /** 建一张提供者表。 */
    static <K, V> ApiProviderMap<K, V> create() {
        return new ApiProviderHashMap<>();
    }

    /** 取提供者；没有时返回 {@code null}。 */
    V get(K key);

    /** 键不存在时登记，返回原有的值（没有时返回 {@code null}）。 */
    V putIfAbsent(K key, V value);
}
