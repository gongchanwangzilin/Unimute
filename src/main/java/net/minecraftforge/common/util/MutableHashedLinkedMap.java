package net.minecraftforge.common.util;

import it.unimi.dsi.fastutil.Hash.Strategy;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenCustomHashMap;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;

/**
 * 带哈希策略与合并函数的**可变**链式映射（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.util.MutableHashedLinkedMap}）。
 *
 * <p><b>它为什么必须真值</b>：创造模式物品栏的内容就是这张表——
 * {@code BuildCreativeModeTabContentsEvent#getEntries()} 返回它，模组在里面 {@code accept(...)} 塞物品，
 * 之后原版按 {@code iterator()} 的顺序把物品铺进栏位。这里错一位，玩家看到的就是「创造栏里多了/少了物品」，
 * 而日志里什么都没有。所以本类按上游逐行移植：**插入序由链表维护，查找由 fastutil 的
 * {@code Object2ObjectOpenCustomHashMap} 承担，两者必须同时正确**——只用 Map 会丢顺序，只用链表会丢 O(1) 查找。
 *
 * <p>三处语义照上游，别「优化」：
 * <ol>
 *   <li>{@code put} 遇到已有键**不移动位置**，只把新旧值交给 {@code merge}（上游默认 {@code (k, v1, v2) -> v2}，
 *       即新值胜出）；</li>
 *   <li>{@code putAfter}/{@code putBefore}/{@code putFirst} 遇到已有键会**先合并再搬位置**，并且
 *       {@code changes} 只加一次（迭代器的快速失败靠这个计数）；</li>
 *   <li>{@code Strategy.BASIC} 用 {@code Objects.hashCode/equals}，{@code Strategy.IDENTITY} 用
 *       {@code System.identityHashCode} 与 {@code a == b}——后者用于「同一个实例才算同一个键」，不能混用。</li>
 * </ol>
 *
 * <p>{@code changes} 是 {@code transient}——上游如此，且它确实不该被序列化：它是「本对象被改过几次」的运行时计数。
 */
public class MutableHashedLinkedMap<K, V> implements Iterable<Map.Entry<K, V>> {

    /** {@code Objects.hashCode/equals} 策略。 */
    public static final Strategy<? super Object> BASIC = new BasicStrategy();

    /** {@code System.identityHashCode} 与 {@code a == b} 策略。 */
    public static final Strategy<? super Object> IDENTITY = new IdentityStrategy();

    private final Strategy<? super K> strategy;
    private final Map<K, Entry> entries;
    private final MergeFunction<K, V> merge;
    private Entry head = null;
    private Entry last = null;
    /** 结构改动次数（不看单纯的值替换），迭代器的快速失败靠它。 */
    private transient int changes = 0;

    public MutableHashedLinkedMap() {
        this(BASIC);
    }

    public MutableHashedLinkedMap(Strategy<? super K> strategy) {
        this(strategy, (k, v1, v2) -> v2);
    }

    public MutableHashedLinkedMap(Strategy<? super K> strategy, MergeFunction<K, V> merge) {
        this.strategy = strategy;
        this.entries = new Object2ObjectOpenCustomHashMap<>(strategy);
        this.merge = merge;
    }

    /**
     * 插入或合并：已有该键时**位置不变**，只是把新旧值交给 {@code merge}；没有则追加到链尾。
     *
     * @return 该键原来的值；原先没有这个键时为 {@code null}
     */
    public V put(K key, V value) {
        var old = entries.get(key);
        if (old != null) {
            V ret = old.value;
            old.value = merge.apply(key, ret, value);
            return ret;
        }

        changes++;

        var self = new Entry(key, value);
        var l = last;
        self.previous = l;
        if (l == null) {
            head = self;
        } else {
            l.next = self;
        }
        last = self;

        entries.put(key, self);
        return null;
    }

    public boolean contains(K key) {
        return this.entries.containsKey(key);
    }

    public boolean isEmpty() {
        return this.entries.isEmpty();
    }

    /**
     * 移除该键并返回它原来的值；表里没有这个键时返回 {@code null}（上游 {@code @Nullable}）。
     *
     * <p>写成 {@code Optional} 链而不是 null 守卫，是为了让「没有这个键」这一态**显式**出现在代码里：
     * 它在调用方眼里是正常结果，不是一个被吞掉的失败。
     */
    public V remove(K key) {
        return Optional.ofNullable(this.entries.remove(key))
                .map(entry -> {
                    remove(entry);
                    return entry.getValue();
                })
                .orElse(null);
    }

    public V get(K key) {
        var entry = entries.get(key);
        return entry == null ? null : entry.getValue();
    }

    @Override
    public Iterator<Map.Entry<K, V>> iterator() {
        return new Iterator<>() {
            private Entry current = head;
            private Entry lastEntry = null;
            private int expectedChanges = changes;

            @Override
            public boolean hasNext() {
                return current != null;
            }

            @Override
            public Map.Entry<K, V> next() {
                if (changes != expectedChanges) {
                    throw new ConcurrentModificationException();
                }

                if (!hasNext()) {
                    throw new NoSuchElementException();
                }

                lastEntry = current;
                current = current.next;
                return lastEntry;
            }

            @Override
            public void remove() {
                if (lastEntry == null) {
                    throw new IllegalStateException("Invalid remove() call, must call next() first");
                }

                if (changes != expectedChanges) {
                    throw new ConcurrentModificationException();
                }

                var removed = entries.remove(lastEntry.getKey());
                if (removed != lastEntry) {
                    throw new ConcurrentModificationException();
                }

                expectedChanges++;
                MutableHashedLinkedMap.this.remove(lastEntry);
                lastEntry = null;
            }
        };
    }

    /**
     * 插到链头。
     *
     * @return 该键原来的值；原先没有这个键时为 {@code null}
     * @see #putBefore(Object, Object, Object)
     */
    public V putFirst(K key, V value) {
        if (head != null) {
            return putBefore(head.getKey(), key, value);
        }
        return put(key, value);
    }

    /**
     * 插到 {@code after} 那条之后；{@code after} 不在表里时退化成 {@link #put}（上游如此）。
     * 已有该键时先合并、再搬到新位置。
     *
     * @return 该键原来的值；原先没有这个键时为 {@code null}
     */
    public V putAfter(K after, K key, V value) {
        var target = entries.get(after);
        if (target == null) {
            return put(key, value);
        }

        V ret = null;
        var entry = entries.get(key);
        if (entry != null) {
            ret = entry.value;
            entry.value = merge.apply(key, ret, value);
            remove(entry);
        } else {
            entry = new Entry(key, value);
            entries.put(key, entry);
        }

        changes++;

        entry.previous = target;
        if (target.next == null) {
            last = target;
        } else {
            target.next.previous = entry;
        }
        entry.next = target.next;

        target.next = entry;
        return ret;
    }

    /**
     * 插到 {@code before} 那条之前；{@code before} 不在表里时退化成 {@link #put}（上游如此）。
     * 已有该键时先合并、再搬到新位置。
     *
     * @return 该键原来的值；原先没有这个键时为 {@code null}
     */
    public V putBefore(K before, K key, V value) {
        var target = entries.get(before);
        if (target == null) {
            return put(key, value);
        }

        V ret = null;
        var entry = entries.get(key);
        if (entry != null) {
            ret = entry.value;
            entry.value = merge.apply(key, ret, value);
            remove(entry);
        } else {
            entry = new Entry(key, value);
            entries.put(key, entry);
        }

        changes++;

        entry.previous = target.previous;
        if (target.previous == null) {
            head = entry;
        } else {
            target.previous.next = entry;
        }
        entry.next = target;

        target.previous = entry;

        return ret;
    }

    private void remove(Entry e) {
        changes++;

        var previous = e.previous;

        if (head == e) {
            head = e.next;
        } else if (e.previous != null) {
            e.previous.next = e.next;
            e.previous = null;
        }

        if (last == e) {
            last = previous;
        } else if (e.next != null) {
            e.next.previous = previous;
            e.next = null;
        }
    }

    /** 上游的合并函数：{@code (key, 旧值, 新值) -> 合并结果}。 */
    public interface MergeFunction<Key, Value> {
        Value apply(Key key, Value left, Value right);
    }

    private class Entry implements Map.Entry<K, V> {
        private final K key;
        private V value;

        private Entry previous;
        private Entry next;

        private Entry(K key, V value) {
            this.key = key;
            this.value = value;
        }

        @Override
        public K getKey() {
            return this.key;
        }

        @Override
        public V getValue() {
            return this.value;
        }

        @Override
        public V setValue(V value) {
            var old = this.value;
            this.value = value;
            return old;
        }

        @Override
        public String toString() {
            return "Entry[" + this.key + ", " + this.value + "]";
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Map.Entry)) {
                return false;
            }

            Map.Entry<?, ?> e = (Map.Entry<?, ?>) o;
            return (key == null ? e.getKey() == null : key.equals(e.getKey()))
                    && (value == null ? e.getValue() == null : value.equals(e.getValue()));
        }

        @Override
        public int hashCode() {
            return (key == null ? 0 : strategy.hashCode(key))
                    ^ (value == null ? 0 : value.hashCode());
        }
    }

    private static class BasicStrategy implements Strategy<Object> {
        @Override
        public int hashCode(Object o) {
            return Objects.hashCode(o);
        }

        @Override
        public boolean equals(Object a, Object b) {
            return Objects.equals(a, b);
        }
    }

    private static class IdentityStrategy implements Strategy<Object> {
        @Override
        public int hashCode(Object o) {
            return System.identityHashCode(o);
        }

        @Override
        public boolean equals(Object a, Object b) {
            return a == b;
        }
    }
}
