package net.fabricmc.fabric.impl.lookup.custom;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.fabricmc.fabric.api.lookup.v1.custom.ApiProviderMap;

/**
 * 上游 {@code fabric-api-lookup-api-v1 1.6.36+1802ada577}（Minecraft 1.20.1）的
 * {@code net.fabricmc.fabric.impl.lookup.custom.ApiProviderHashMap}。
 *
 * <p><b>依据</b>：同一个 jar 的 {@code javap -p -s} 与 {@code javap -p -c}：字段
 * {@code private volatile Map<K, V> lookups}；公开无参构造器；{@code get(K)} 一次 volatile 读、
 * 无同步块；{@code synchronized putIfAbsent(K, V)} 先两条 {@code requireNonNull}
 * （{@code "Key may not be null."} / {@code "Provider may not be null."}），拷一份新表、在新表上
 * {@code putIfAbsent}、再把 volatile 字段换过去、返回旧值。
 *
 * <h2>为什么是「拷一份再换」而不是原地写</h2>
 *
 * <p>查找在游戏里是每帧路径（方块/物品每次被问 API 都走一次），读者不应该等写者。上游的形态是
 * <b>读无锁、写串行</b>：{@code get} 只读一个 volatile 引用，{@code putIfAbsent} 在锁里换整张表。
 * 这里保持同一形态——换成 {@code ConcurrentHashMap} 语义上也对，但那是另一种并发故事，
 * 将来排查「为什么这里不用锁」时不该多一个解释。
 */
public final class ApiProviderHashMap<K, V> implements ApiProviderMap<K, V> {

    private volatile Map<K, V> lookups = new HashMap<>();

    public ApiProviderHashMap() {
    }

    @Override
    public V get(K key) {
        return lookups.get(key);
    }

    @Override
    public synchronized V putIfAbsent(K key, V value) {
        Objects.requireNonNull(key, "Key may not be null.");
        Objects.requireNonNull(value, "Provider may not be null.");
        Map<K, V> copied = new HashMap<>(lookups);
        V previous = copied.putIfAbsent(key, value);
        lookups = copied;
        return previous;
    }
}
