package net.minecraftforge.registries;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import com.mojang.serialization.Codec;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntRBTreeMap;
import net.minecraft.class_2487;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6880;

/**
 * 一张具体的注册表（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.registries.ForgeRegistry}）。
 *
 * <p><b>为什么有这个类</b>：它被 4 个语料类直接引用，而且模组调的是它的**薄查询**——
 * {@code addAlias(ResourceLocation, ResourceLocation)}、{@code getID(Object)}、{@code getValue(int)}。
 * 这三个不需要注册表引擎：手里有一份「id → 值」「键 → id」「别名 → 正式键」的映射就能答。
 * 同时 {@link RegistryManager#getRegistry} 与 {@link RegisterEvent} 的构造器形参在上游就是它，
 * 少了它那两处描述符对不上（模组链接期 {@code NoSuchMethodError}）。
 *
 * <p><b>做到哪一步</b>（主导者 2026-11-30 裁定：薄查询真做，引擎内部件只声明并抛）：
 * <ul>
 *   <li><b>真做</b>：{@code register} 三个重载、{@code getValue}/{@code getKey}/{@code getID} 的各形态、
 *       {@code addAlias}、{@code containsKey}/{@code containsValue}/{@code isEmpty}、
 *       {@code getKeys}/{@code getValues}/{@code getKey(int)}、{@code iterator}、{@code clear}、
 *       {@code getRegistryName}/{@code getRegistryKey}。别名按上游语义参与查值：查 {@code src} 会落到 {@code dst}。</li>
 *   <li><b>声明并抛</b>：{@code getCodec}、{@code getResourceKey}、{@code getHolder} 三形态、
 *       {@code getEntries}、{@code getSlaveMap}/{@code setSlaveMap}、{@code getDefaultKey}、{@code bake} 与
 *       {@code getDelegate} 一族——它们要么要 {@code Holder} 的委托表、要么要 codec/标签管理器，都是引擎件。
 *       抛而不是返回空集：一张空表会让模组把「我们没有引擎」读成「这张表里什么都没有」。</li>
 *   <li><b>不声明</b>：{@code tags()}（要 {@code ITagManager}，本树没有那个类型）。调用会得到
 *       {@code NoSuchMethodError}——明确，而不是假值。</li>
 * </ul>
 *
 * <p><b>这张表的 id 与键从哪来</b>：由 {@link #register} 喂进来。宿主自己的注册路径走
 * {@code dev.unimute.host.shims.ForgeRegistryHandle}，不经过本类；本类服务于模组直接持有
 * {@code ForgeRegistry} 的形态（{@code RegistryManager.ACTIVE.getRegistry(...)} 的返回值）。
 *
 * @param <V> 注册值类型
 */
public class ForgeRegistry<V> implements IForgeRegistry<V>, Iterator<V>, IForgeRegistryModifiable<V> {

    private final class_2960 registryName;
    private final Map<Integer, V> valueById = new TreeMap<>();
    private final Map<Integer, class_2960> keyById = new TreeMap<>();
    private final Map<V, Integer> idByValue = new IdentityHashMap<>();
    private final Map<String, Integer> idByKey = new HashMap<>();
    private final Map<String, class_2960> aliases = new HashMap<>();
    private int nextId;
    private int cursor;
    private boolean locked;

    /**
     * @param registryName 这张表的名字（{@code minecraft:item} 这类）；未知时给 {@code null}，
     *                     此时 {@link #getRegistryName()} / {@link #getRegistryKey()} 带原因抛，不编一个名字
     */
    public ForgeRegistry(class_2960 registryName) {
        this.registryName = registryName;
    }

    @Override
    public void register(String key, V value) {
        Objects.requireNonNull(key, "key");
        register(nextId, new class_2960(key), value);
        nextId++;
    }

    /** 上游 {@code register(ResourceLocation, V)}：键已经是标识符形态。 */
    public void register(class_2960 key, V value) {
        Objects.requireNonNull(key, "key");
        register(nextId, key, value);
        nextId++;
    }

    /**
     * 上游 {@code register(int id, ResourceLocation key, V value)}：由引擎指定序号。
     *
     * <p>同一个序号或同一个键被重复登记时上游抛 {@link IllegalArgumentException}（注册项冲突），这里同样抛。
     */
    public void register(int id, class_2960 key, V value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        if (locked) {
            throw new IllegalStateException("ForgeRegistry[" + registryName + "] 已冻结（freeze 之后不接受新注册项）");
        }
        if (valueById.containsKey(id) || idByKey.containsKey(key.toString())) {
            throw new IllegalArgumentException("注册项冲突: id=" + id + " key=" + key
                    + "（同一张表里 id 与键都必须唯一）");
        }
        valueById.put(id, value);
        keyById.put(id, key);
        idByValue.put(value, id);
        idByKey.put(key.toString(), id);
    }

    /**
     * 别名：上游用它在旧键与新键之间搭桥（数据包跨版本搬移注册项）。
     *
     * <p>上游允许 {@code src == dst}，也允许覆盖已有别名——这里同样覆盖，不做额外判断。
     */
    public void addAlias(class_2960 src, class_2960 dst) {
        Objects.requireNonNull(src, "src");
        Objects.requireNonNull(dst, "dst");
        aliases.put(src.toString(), dst);
    }

    @Override
    public V getValue(class_2960 key) {
        Integer id = idByKey.get(resolveAlias(key).toString());
        return id == null ? null : valueById.get(id);
    }

    /** 上游 {@code getValue(int id)}：不存在的序号返回 {@code null}。 */
    public V getValue(int id) {
        return valueById.get(id);
    }

    /** 上游 {@code getRaw(ResourceLocation)}：不走别名解析的直查。 */
    public V getRaw(class_2960 key) {
        Integer id = idByKey.get(key.toString());
        return id == null ? null : valueById.get(id);
    }

    @Override
    public class_2960 getKey(V value) {
        Integer id = idByValue.get(value);
        return id == null ? null : keyById.get(id);
    }

    /** 上游 {@code getID(V)}：查不到返回 {@code -1}（上游同）。 */
    public int getID(V value) {
        Integer id = idByValue.get(value);
        return id == null ? -1 : id;
    }

    /** 上游 {@code getID(ResourceLocation)}：查不到返回 {@code -1}。 */
    public int getID(class_2960 name) {
        if (name == null) {
            return -1;
        }
        Integer id = idByKey.get(resolveAlias(name).toString());
        return id == null ? -1 : id;
    }

    /**
     * 上游 {@code getKey(int)}：序号 → 注册表键（{@code ResourceKey<V>}），不存在的序号返回 {@code null}。
     *
     * <p>返回类型是**键**不是标识符：上游声明 {@code ResourceKey<V> getKey(int)}，写成 {@code ResourceLocation}
     * 能编过但描述符对不上。键由「表名 + 标识符」现算，所以本表没有表名时这里会抛（那本来也答不出键）。
     */
    public class_5321<V> getKey(int id) {
        class_2960 location = keyById.get(id);
        return location == null ? null : class_5321.method_29179(getRegistryKey(), location);
    }

    public boolean containsKey(class_2960 key) {
        return key != null && idByKey.containsKey(resolveAlias(key).toString());
    }

    public boolean containsValue(V value) {
        return value != null && idByValue.containsKey(value);
    }

    public boolean isEmpty() {
        return valueById.isEmpty();
    }

    public Set<class_2960> getKeys() {
        return Collections.unmodifiableSet(Set.copyOf(keyById.values()));
    }

    public Collection<V> getValues() {
        return Collections.unmodifiableList(new ArrayList<>(valueById.values()));
    }

    /**
     * 上游 {@code ForgeRegistry} **自身就是迭代器**（它实现 {@code Iterator<V>}），不是返回一个新的迭代器对象：
     * 模组里 {@code for (var v : registry)} 走的是 {@link #hasNext()}/{@link #next()}。顺序按序号升序。
     */
    public Iterator<V> iterator() {
        cursor = 0;
        return this;
    }

    @Override
    public boolean hasNext() {
        return cursor < valueById.size();
    }

    @Override
    public V next() {
        List<V> ordered = new ArrayList<>(valueById.values());
        if (cursor >= ordered.size()) {
            throw new java.util.NoSuchElementException("ForgeRegistry[" + registryName + "] 迭代越界");
        }
        return ordered.get(cursor++);
    }

    /**
     * 上游 {@code remove(ResourceLocation)}：按键摘掉一项，**返回被摘掉的值**；本来就没有返回 {@code null}。
     *
     * <p>返回类型必须是 {@code V}——{@code IForgeRegistryModifiable#remove} 就是这么声明的，
     * 写成 {@code boolean} 能编过，但实现不了那个接口，模组按接口调时描述符也对不上。
     */
    @Override
    public V remove(class_2960 key) {
        Integer id = idByKey.remove(resolveAlias(key).toString());
        return id == null ? null : dropById(id);
    }

    private V dropById(Integer id) {
        keyById.remove(id);
        V removed = valueById.remove(id);
        idByValue.remove(removed);
        return removed;
    }

    /**
     * 「键 → 序号」的导出（<b>非上游成员</b>）：本表的 {@code idByKey} 摊平，不需要引擎。
     *
     * <p>名字刻意不叫 {@code write()}：上游的 {@code write()} 是把整张快照序列化成 {@code CompoundTag}，
     * 返回类型是 {@code CompoundTag} 而不是 {@code Map}——两个不同的东西用同一个名字，
     * 模组按上游描述符链接时就会错，所以这里改名避开。
     */
    public Map<class_2960, Integer> writeIds() {
        Map<class_2960, Integer> out = new TreeMap<>(java.util.Comparator.comparing(class_2960::toString));
        for (Map.Entry<String, Integer> e : idByKey.entrySet()) {
            out.put(new class_2960(e.getKey()), e.getValue());
        }
        return out;
    }

    /** 未实现：上游 {@code write()} 把整张快照序列化成 NBT，需要引擎的快照件。返回类型 {@code CompoundTag}。 */
    public class_2487 write() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#write 需要引擎快照（Snapshot）的序列化，宿主尚未实现");
    }

    /** 上游 {@code freeze()}：注册结束后锁表，之后的 {@link #register} 应被拒绝。 */
    public void freeze() {
        locked = true;
    }

    /** 上游 {@code unfreeze()}：重载时解锁。 */
    public void unfreeze() {
        locked = false;
    }

    /** 上游 {@code isLocked()}。 */
    public boolean isLocked() {
        return locked;
    }

    /** 清空这张表（上游在数据包重载与关闭时调）。别名一并清掉。 */
    public void clear() {
        valueById.clear();
        keyById.clear();
        idByValue.clear();
        idByKey.clear();
        aliases.clear();
    }

    @Override
    public class_2960 getRegistryName() {
        if (registryName == null) {
            throw new IllegalStateException("ForgeRegistry 没有名字（构造时给了 null），"
                    + "上游这时同样无法回答表名；不编一个 minecraft:unknown 之类的假值");
        }
        return registryName;
    }

    /** 上游 {@code getRegistryKey(ResourceKey<Registry<V>>)}：由表名折出的注册表键。 */
    @SuppressWarnings("unchecked")
    public class_5321<? extends net.minecraft.class_2378<V>> getRegistryKey() {
        return (class_5321<? extends net.minecraft.class_2378<V>>) (class_5321<?>) class_5321
                .method_29180(getRegistryName());
    }

    private class_2960 resolveAlias(class_2960 key) {
        class_2960 current = key;
        for (int hop = 0; hop < 8; hop++) {
            class_2960 next = aliases.get(current.toString());
            if (next == null || next.equals(current)) {
                return current;
            }
            current = next;
        }
        return current;
    }

    // ---- 引擎件：声明并抛（见类注释。）----

    /** 未实现：要一张 codec 表。返回类型按上游声明为 {@code Codec<V>}，不写成 {@code Object}。 */
    public Codec<V> getCodec() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getCodec 需要注册表引擎的 codec 表，宿主尚未实现");
    }

    /** 未实现：要 {@code Holder} 委托表。 */
    public Optional<class_5321<V>> getResourceKey(V value) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getResourceKey 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：要 {@code Holder} 委托表。 */
    public Optional<class_6880<V>> getHolder(class_5321<V> key) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getHolder 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：要 {@code Holder} 委托表。 */
    public Optional<class_6880<V>> getHolder(class_2960 location) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getHolder 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：要 {@code Holder} 委托表。 */
    public Optional<class_6880<V>> getHolder(V value) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getHolder 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：要 {@code ResourceKey → 值} 的条目视图，含未落地的占位。 */
    public Set<Map.Entry<class_5321<V>, V>> getEntries() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getEntries 需要引擎的条目视图（含未落地占位），宿主尚未实现");
    }

    /** 未实现：上游的附加数据槽。 */
    public <T> T getSlaveMap(class_2960 name, Class<T> type) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getSlaveMap(" + name + ") 需要引擎的附加数据槽，宿主尚未实现");
    }

    /** 未实现：上游的附加数据槽。 */
    public void setSlaveMap(class_2960 name, Object obj) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#setSlaveMap(" + name + ") 需要引擎的附加数据槽，宿主尚未实现");
    }

    /** 未实现：默认键来自引擎的 {@code MissingMappingsEvent} 流程。 */
    public class_2960 getDefaultKey() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getDefaultKey 需要 MissingMappingsEvent 流程，宿主尚未实现");
    }

    /** 未实现：冻结编目（上游在注册结束时调）。 */
    public void bake() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#bake 需要编目冻结流程，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public Optional<class_6880.class_6881<V>> getDelegate(class_5321<V> rkey) {
        throw new UnsupportedOperationException("ForgeRegistry#getDelegate 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public Optional<class_6880.class_6881<V>> getDelegate(class_2960 key) {
        throw new UnsupportedOperationException("ForgeRegistry#getDelegate 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public Optional<class_6880.class_6881<V>> getDelegate(V value) {
        throw new UnsupportedOperationException("ForgeRegistry#getDelegate 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public class_6880.class_6883<V> getDelegateOrThrow(class_5321<V> rkey) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getDelegateOrThrow 需要 Holder 委托表，宿主尚未实现；不编一个委托对象冒充");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public class_6880.class_6883<V> getDelegateOrThrow(class_2960 key) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getDelegateOrThrow 需要 Holder 委托表，宿主尚未实现；不编一个委托对象冒充");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public class_6880.class_6883<V> getDelegateOrThrow(V value) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getDelegateOrThrow 需要 Holder 委托表，宿主尚未实现；不编一个委托对象冒充");
    }

    // 不声明 getMissingEvent(ResourceLocation, Object2IntMap)：上游返回 MissingMappingsEvent，
    // 那个类型本树没有。声明成 void 会让「同名不同描述符」的调用看起来链接得上，实际仍是 NoSuchMethodError——
    // 与其给一个会误导的形状，不如让调用明确失败。

    /** 未实现：同步包数据由引擎生成。返回类型按上游声明为 {@code FriendlyByteBuf}。 */
    public class_2540 getPacketData() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getPacketData 需要同步包引擎（HandshakeMessages.S2CRegistry），宿主尚未实现");
    }

    /** 未实现：快照是引擎内部件。返回类型按上游声明为 {@link Snapshot}。 */
    public Snapshot makeSnapshot() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#makeSnapshot 需要引擎快照（Snapshot），宿主尚未实现");
    }

    /** 未实现：从网络同步灌入 id 表，由引擎驱动。 */
    public void loadIds(Object2IntMap<class_2960> missing, Map<class_2960, Integer> remaps,
                        Object2IntMap<class_2960> idToKey, Map<Integer, V> keyToValue,
                        ForgeRegistry<V> callback, class_2960 defaultKey) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#loadIds 是客户端同步路径，需要引擎，宿主尚未实现");
    }

    /** 未实现：读存档里的注册表块，需要引擎的序列化形态。返回类型按上游是 {@link Snapshot}。 */
    public Snapshot read(class_2487 tag) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#read(CompoundTag) 需要引擎的存档形态，宿主尚未实现");
    }

    /** 未实现：读网络缓冲里的注册表块。返回类型按上游是 {@link Snapshot}。 */
    public Snapshot read(class_2540 buf) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#read(FriendlyByteBuf) 需要引擎的网络形态，宿主尚未实现");
    }

    /** 未实现：上游的 codec 编码一半。返回类型按上游是 {@code DataResult<T>}。 */
    public <T> DataResult<T> encode(V input, DynamicOps<T> ops, T prefix) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#encode 需要注册表 codec 表，宿主尚未实现");
    }

    /** 未实现：上游的 codec 解码一半。返回类型按上游是 {@code DataResult<Pair<V, T>>}。 */
    public <T> DataResult<Pair<V, T>> decode(DynamicOps<T> ops, T input) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#decode 需要注册表 codec 表，宿主尚未实现");
    }

    /**
     * 上游 {@code ForgeRegistry.Snapshot}：一次注册表快照（id 表 + 别名 + 屏蔽 + 覆盖）。
     *
     * <p>这里只声明**类型与它的公开字段**，因为 {@link #makeSnapshot()} 在本仓一律抛——
     * 模组拿不到实例，所以不存在「拿到一个空快照当真的用」的路径。上游快照的
     * {@code write}/{@code read}/{@code apply} 等成员一个都不声明，调用得到 {@code NoSuchMethodError}
     * （明确），而不是一个编造的空结果。
     */
    public static class Snapshot {

        public final Object2IntMap<class_2960> ids = new Object2IntRBTreeMap<>();
        public final Map<class_2960, class_2960> aliases = new TreeMap<>();
        public final IntSet blocked = new IntRBTreeSet();
        public final Map<class_2960, String> overrides = new TreeMap<>();
    }

    @Override
    public String toString() {
        return "ForgeRegistry[" + (registryName == null ? "<unnamed>" : registryName.toString())
                + " entries=" + valueById.size() + "]";
    }
}
