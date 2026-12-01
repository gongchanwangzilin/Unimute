package net.minecraftforge.registries;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import dev.unimute.host.RegistryBridge;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntRBTreeMap;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.class_2378;
import net.minecraft.class_2487;
import net.minecraft.class_2540;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6880;

/**
 * 一张注册表（对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.registries.ForgeRegistry}）。
 *
 * <p>上游 {@code IForgeRegistry} 是接口，{@code RegistryManager#getRegistry} 返回的却是这个<b>具体类</b>
 * ——所以只提供接口不够：模组拿 {@code ForgeRegistry<Item> reg = RegistryManager.ACTIVE.getRegistry(...)}
 * 之后会直接调这个类的方法，方法描述符里写的也是它。我们运行期不能没有这个类型（唯一主导原则：
 * 上游 jar 不进 classpath，这类类型由我们作答）。
 *
 * <h2>两个身份入口，名字不许混用</h2>
 *
 * <ul>
 *   <li>{@link #registryKeyName()}：<b>宿主侧</b>的内部名字（{@code minecraft:item}），返回 {@code String}。
 *       它是 {@code RegistryBridge.REGISTRY_NAME_METHOD} 指向的那个方法——落地台账按它识别表。</li>
 *   <li>{@link #getRegistryName()}：<b>上游面</b>的签名，返回 {@code ResourceLocation}（上游:30）。
 *       同名不同返回类型会让模组链接期 {@code NoSuchMethodError}，所以两者必须分开。</li>
 * </ul>
 *
 * <h2>两套构造入口：字符串名（宿主）与标识符名（上游面）</h2>
 *
 * <p>{@code protected ForgeRegistry(String)} 是宿主侧的构造入口——{@code ForgeRegistryHandle} 用它，
 * 保证「同一张表永远同一个实例」。{@code public ForgeRegistry(ResourceLocation)} 是按上游面给的构造入口，
 * 两种入口落到<b>同一条</b>名字字段上，不会造出两个身份。可见性上，字符串版保持 {@code protected}：
 * 让任何人随手 new 一张同名的表，正是「同名两个身份」的来源。
 *
 * <h2>已实现（逐条对上游）</h2>
 *
 * <p>{@code register(String,V)}、{@code register(ResourceLocation,V)}、{@code containsKey}、{@code containsValue}、
 * {@code isEmpty}、{@code getValue}、{@code getKey}、{@code getResourceKey}、{@code getKeys}、{@code getValues}、
 * {@code getEntries}、{@code getDefaultKey}、{@code getRegistryKey}、{@code getRegistryName}、{@code tags}、
 * 以及 {@code Iterable}（模组 {@code for (var e : ForgeRegistries.ITEMS)} 走的就是它）。
 * 取值一律来自这一次运行的原版注册表；表不在或宿主没挂上时带码抛——那两种情形下的空值会被模组读成
 * 「这个东西不存在」，把我们的视野缺失算成模组数据缺失。
 *
 * <p>另一侧补进来的成员一并落地：{@code addAlias}、{@code getRaw}、{@code register(int,ResourceLocation,V)}、
 * {@code remove}、{@code writeIds}、{@code freeze}/{@code unfreeze}/{@code isLocked}/{@code lock}、
 * {@code clear}、{@code hasNext}/{@code next}（上游 {@code ForgeRegistry} 自身也实现 {@code Iterator}），
 * 以及 codec / {@code Holder} 委托面、{@code Snapshot} 类型。
 *
 * <h2>数字 id（{@code getID} 家族）：本次运行内稳定，如实标注</h2>
 *
 * <p>上游在装填期按 id 映射表给每个值分配一个 int（{@code IdMappingEvent} 的来源），
 * <b>我们不做那份映射</b>。所以这里给的是<b>本次运行内</b>按首次问答顺序分配、之后不再变化的代用 id，
 * 只保证「同一个值在同一次运行里恒等 / 不同值不同 id / 不在表里给 -1（上游同样给 -1）」。
 * 由 {@code register(int,ResourceLocation,V)}（引擎内部路径）登记的值，用调用方给的 id，优先于代用 id。
 * 它不跨运行稳定，也不与上游的 id 数值一致——这一点写在这里，因为模组若把它持久化到存档，
 * 那就不是我们能保证的语义；跟着它走的分支会拿到一个自洽但非上游数值的 id。
 *
 * <p><b>引擎件声明并抛</b>：{@code getCodec}、{@code getHolder*}、{@code getDelegate*}、{@code getSlaveMap}、
 * {@code bake}、{@code makeSnapshot}/{@code read}/{@code write}/{@code encode}/{@code decode} 需要注册表引擎的
 * codec 表 / {@code Holder} 委托表 / 快照序列化。它们按上游描述符声明，调用即抛——抛而不是返回空集，
 * 因为一张空表会让模组把「我们没有引擎」读成「这张表里什么都没有」。
 *
 * @param <T> 注册值类型（{@code Item}、{@code Block}、{@code EntityType} …）
 */
public class ForgeRegistry<T> implements IForgeRegistry<T>, IForgeRegistryInternal<T>,
        IForgeRegistryModifiable<T>, ILockableRegistry, Iterator<T> {

    /** 这张表的键（{@code minecraft:item}），宿主侧内部名字。 */
    private final String registryName;

    /** 标签管理面：懒建、按实例缓存。 */
    private net.minecraftforge.registries.tags.ITagManager<T> tagManager;

    /** 本次运行的数字 id 分配表（见类文档）。只增不改，保证同一次运行内恒等。 */
    private final Map<Object, Integer> numericIds = new LinkedHashMap<>();

    /** 别名表：{@code src → dst}，查值/查 id 时先解析（上游数据包跨版本搬移注册项用的是它）。 */
    private final Map<String, class_2960> aliases = new HashMap<>();

    /** 引擎内部路径（{@code register(int,·)}）登记进来的值：id → 值。 */
    private final Map<Integer, T> valueById = new TreeMap<>();

    /** 引擎内部路径登记进来的键：id → 标识符。 */
    private final Map<Integer, class_2960> keyById = new TreeMap<>();

    /** 引擎内部路径登记进来的反向表：值 → id。 */
    private final Map<T, Integer> idByValue = new IdentityHashMap<>();

    /** 引擎内部路径登记进来的反向表：标识符文本 → id。 */
    private final Map<String, Integer> idByKey = new HashMap<>();

    /** 下一个由 {@link #register(String, Object)} 分配的序号（上游由引擎指定）。 */
    private int nextId;

    /** {@link #iterator()} 之外直接调 {@link #hasNext()}/{@link #next()} 时的游标（上游同）。 */
    private int cursor;

    /** 是否已上锁（{@code freeze()} 之后拒绝新注册项）。 */
    private boolean locked;

    /**
     * 构造一张表（宿主侧入口，字符串名）。
     *
     * <p>可见性是 {@code protected} 而不是 {@code public}：上游的构造器要
     * {@code RegistryManager}/{@code RegistryBuilder} 才能给全参数，而我们这边只有宿主侧的句柄工厂
     * 知道「同一张表必须同一实例」。唯一实例由
     * {@code dev.unimute.host.shims.ForgeRegistryHandle#of} 保证。
     */
    protected ForgeRegistry(String registryName) {
        this.registryName = Objects.requireNonNull(registryName, "registryName");
    }

    /**
     * 构造一张表（上游面入口，标识符名）。
     *
     * <p>与字符串版落到同一条名字字段上；{@code null} 在构造期就拒——一张没有名字的表答不出
     * {@code getRegistryKey()}，让它在构造期失败比在第一次查询时失败更容易定位。
     *
     * @throws NullPointerException {@code registryName} 为 null
     */
    public ForgeRegistry(class_2960 registryName) {
        this(Objects.requireNonNull(registryName, "registryName").toString());
    }

    /**
     * 这张表的键（{@code minecraft:item}），<b>宿主侧</b>的内部名字。
     *
     * <p>方法名是契约：{@code RegistryBridge} 按这个名字问注册表实例的身份（{@code REGISTRY_NAME_METHOD}）。
     * 上游面的 {@link #getRegistryName()} 是另一个方法，返回 {@code ResourceLocation}。
     */
    public String registryKeyName() {
        return this.registryName;
    }

    /** 这张表的标签管理器；同一个实例永远给同一个管理器。 */
    @Override
    @SuppressWarnings("unchecked")
    public net.minecraftforge.registries.tags.ITagManager<T> tags() {
        net.minecraftforge.registries.tags.ITagManager<T> manager = this.tagManager;
        if (manager == null) {
            manager = (net.minecraftforge.registries.tags.ITagManager<T>)
                    (net.minecraftforge.registries.tags.ITagManager<?>)
                            dev.unimute.host.shims.ForgeTagManager.of(this.registryName);
            this.tagManager = manager;
        }
        return manager;
    }

    @Override
    public class_2960 getRegistryName() {
        return (class_2960) RegistryBridge.identifierOf(namespace(), path());
    }

    @Override
    public class_5321<?> getRegistryKey() {
        return (class_5321<?>) RegistryBridge.registryKeyOf(this.registryName);
    }

    /**
     * 立即注册一个值。
     *
     * <p>上游在这里直接落进注册表。我们的落地要经过总线时机，所以转成延迟项：
     * {@code key} 是 {@code namespace:path}，供应者就是这个值本身。落地失败会带码进报告
     * （{@code DuplicateKey}/{@code NotBootstrapped} 一类），不会静默丢掉。
     *
     * @throws IllegalStateException 这张表已上锁（{@code freeze()} 之后）
     */
    @Override
    public void register(String key, T value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        requireUnlocked("register(" + key + ")");
        RegistryBridge.deferred(namespaceOf(key), pathOf(key), this, () -> value);
    }

    /** 与 {@link #register(String, Object)} 同一条路径，键已经是标识符。 */
    @Override
    public void register(class_2960 key, T value) {
        Objects.requireNonNull(key, "key");
        register(key.method_12836() + ":" + key.method_12832(), value);
    }

    /**
     * 上游 {@code register(int id, ResourceLocation key, V value)}：由引擎指定序号（内部路径）。
     *
     * <p>同一个序号或同一个键被重复登记时上游抛 {@link IllegalArgumentException}（注册项冲突），这里同样抛。
     * 这条路径登记的值只进本实例的 id 表，不进原版注册表——它不走 {@code RegistryBridge} 的落地时机。
     * 模组面向的登记入口是 {@link #register(String, Object)}，那条走真实落地。
     */
    @Override
    public void register(int id, class_2960 key, T value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        requireUnlocked("register(" + id + ", " + key + ")");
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

    /**
     * 按标识符查这张表里的值。
     *
     * <p>真值来自<b>这一次运行的原版注册表</b>。上游在这里找不到时返回 {@code null}，模组也照此判空——
     * 所以「表里没有这一条」给 {@code null} 是<b>真实答案</b>，不是我们的降级；
     * 只有「这张表本身不存在」或「宿主还没挂上」才带码抛。
     *
     * <p>先查本实例的 id 表（只含 {@code register(int,·)} 登记的内部项），再走原版注册表；别名在两条
     * 之前解析。
     */
    @Override
    public T getValue(class_2960 key) {
        Objects.requireNonNull(key, "key");
        return valueOf(resolveAlias(key));
    }

    /** 上游 {@code getRaw(ResourceLocation)}：不走别名解析的直查。 */
    public T getRaw(class_2960 key) {
        Objects.requireNonNull(key, "key");
        return valueOf(key);
    }

    @Override
    public T getValue(int id) {
        T local = valueById.get(id);
        if (local != null) {
            return local;
        }
        for (Map.Entry<Object, Integer> entry : this.numericIds.entrySet()) {
            if (entry.getValue() == id) {
                @SuppressWarnings("unchecked")
                T value = (T) RegistryBridge.valueOf(this.registryName,
                        ((class_2960) entry.getKey()).method_12836(),
                        ((class_2960) entry.getKey()).method_12832()).orElse(null);
                return value;
            }
        }
        return null;
    }

    /** 按值反查标识符；值不在这张表里时给 {@code null}（上游同样如此）。缺失的两种情形见 {@link #getValue}。 */
    @Override
    public class_2960 getKey(T value) {
        Objects.requireNonNull(value, "value");
        Integer localId = idByValue.get(value);
        if (localId != null) {
            return keyById.get(localId);
        }
        return (class_2960) RegistryBridge.keyOf(this.registryName, value).orElse(null);
    }

    /** 上游:39——`getValue` 非空即为包含；两条判据不各写一遍，避免「包含但不取值」。 */
    @Override
    public boolean containsKey(class_2960 key) {
        return getValue(key) != null;
    }

    /** 上游:40——`getKey` 非空即为包含。 */
    @Override
    public boolean containsValue(T value) {
        return getKey(value) != null;
    }

    /** 上游:41。 */
    @Override
    public boolean isEmpty() {
        return getEntries().isEmpty();
    }

    /** 上游:45——我们不持有「默认项」这个状态，给上游「没设默认」时的取值。 */
    @Override
    public class_2960 getDefaultKey() {
        return null;
    }

    /**
     * 上游:46——键读得出来就给 {@code ResourceKey}，值不在表里则 {@code Optional.empty()}。
     *
     * <p>用 {@link Optional#ofNullable} 链表达「缺席」而不是写一个「读到 null 就 return」的空分支：
     * 分支一存在就等于「静默返回默认值」，那是 SC003 明令要拦的形态。
     */
    @Override
    @SuppressWarnings("unchecked")
    public Optional<class_5321<T>> getResourceKey(T value) {
        return Optional.ofNullable(getKey(value))
                .map(key -> (class_5321<T>) RegistryBridge.resourceKeyOf(this.registryName, key));
    }

    /** 上游:48——全部键，来自同一次读取（与 {@link #getValues()}、{@link #getEntries()} 同一份内容）。 */
    @Override
    public Set<class_2960> getKeys() {
        Set<class_2960> keys = new LinkedHashSet<>();
        for (Map.Entry<class_5321<T>, T> entry : getEntries()) {
            keys.add((class_2960) entry.getKey().method_29177());
        }
        return Set.copyOf(keys);
    }

    /** 上游:49。 */
    @Override
    public Collection<T> getValues() {
        Collection<T> values = new ArrayList<>();
        for (Map.Entry<class_5321<T>, T> entry : getEntries()) {
            values.add(entry.getValue());
        }
        return List.copyOf(values);
    }

    /**
     * 上游:50——全部「键 → 值」条目。
     *
     * <p>读的是这张表的 {@code entrySet()}（活视图），随后复制成不可变副本：把活视图交给模组，
     * 模组在遍历中注册新值会抛 {@code ConcurrentModificationException}，而栈顶看起来像模组的问题。
     */
    @Override
    @SuppressWarnings("unchecked")
    public Set<Map.Entry<class_5321<T>, T>> getEntries() {
        Set<Map.Entry<class_5321<T>, T>> entries = new LinkedHashSet<>();
        for (Object raw : RegistryBridge.entriesOf(this.registryName)) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) raw;
            entries.add(Map.entry((class_5321<T>) entry.getKey(), (T) entry.getValue()));
        }
        return Set.copyOf(entries);
    }

    /** 上游继承自 {@code Iterable<V>}（上游:27）：模组 {@code for (var e : ForgeRegistries.ITEMS)} 走这里。 */
    @Override
    public Iterator<T> iterator() {
        return getValues().iterator();
    }

    /** 上游 {@code ForgeRegistry} 自身也是 {@code Iterator<V>}：顺序按序号升序。 */
    @Override
    public boolean hasNext() {
        return cursor < getValues().size();
    }

    /** 上游 {@code Iterator#next()}；越界时抛 {@link java.util.NoSuchElementException}。 */
    @Override
    public T next() {
        List<T> ordered = new ArrayList<>(getValues());
        if (cursor >= ordered.size()) {
            throw new java.util.NoSuchElementException("ForgeRegistry[" + registryName + "] 迭代越界");
        }
        return ordered.get(cursor++);
    }

    // ---- 数字 id（见类文档：本次运行内稳定、非上游数值） ----

    /** 上游:247——这个值在本表的数字 id；不在表里给 {@code -1}（上游同样如此）。 */
    public int getID(T value) {
        Objects.requireNonNull(value, "value");
        Integer localId = idByValue.get(value);
        if (localId != null) {
            return localId;
        }
        class_2960 key = getKey(value);
        return key == null ? -1 : idOf(key);
    }

    /** 上游:254——这个标识符在本表的数字 id；不在表里给 {@code -1}。 */
    public int getID(class_2960 key) {
        if (key == null) {
            return -1;
        }
        class_2960 resolved = resolveAlias(key);
        Integer localId = idByKey.get(resolved.toString());
        if (localId != null) {
            return localId;
        }
        return containsKey(resolved) ? idOf(resolved) : -1;
    }

    /** 上游:274——按数字 id 反查键；没有这一格给 {@code null}。 */
    public class_5321<T> getKey(int id) {
        class_2960 local = keyById.get(id);
        if (local != null) {
            return resourceKeyOf(local);
        }
        for (Map.Entry<Object, Integer> entry : this.numericIds.entrySet()) {
            if (entry.getValue() == id) {
                return resourceKeyOf((class_2960) entry.getKey());
            }
        }
        return null;
    }

    /**
     * 分配（或取回）一个标识符的代用 id：按首次问答顺序递增，同一次运行内不再变化。
     *
     * <p>用 {@link Map#computeIfAbsent} 而不是「先 contains 再 put」：后者在并发注册下会给出两个 id，
     * 而它们都自称是对的。顺序本身不重要（模组只做恒等比较与查表），稳定性才是。
     */
    private int idOf(Object key) {
        synchronized (this.numericIds) {
            return this.numericIds.computeIfAbsent(key, ignored -> this.numericIds.size());
        }
    }

    // ---- 可增删视图 / 锁（IForgeRegistryModifiable / ILockableRegistry） ----

    /**
     * 上游 {@code remove(ResourceLocation)}：按键摘掉一项，**返回被摘掉的值**；本来就没有返回 {@code null}。
     *
     * <p>只摘得掉 {@code register(int,·)} 登记进来的内部项。原版注册表没有删除入口，所以对一个真实存在的
     * 注册项调用这里会**带原因抛**，而不是返回 {@code null} 让调用方把「删掉了」与「本来就没有」当成同一件事。
     *
     * @throws UnsupportedOperationException 这一项存在，但它来自原版注册表，摘不掉
     */
    @Override
    public T remove(class_2960 key) {
        Objects.requireNonNull(key, "key");
        class_2960 resolved = resolveAlias(key);
        Integer id = idByKey.remove(resolved.toString());
        if (id != null) {
            return dropById(id);
        }
        if (valueOf(resolved) != null) {
            throw new UnsupportedOperationException(
                    "ForgeRegistry#remove(" + resolved + ") 摘不掉：这一项来自原版注册表，宿主没有删除入口");
        }
        return null;
    }

    private T dropById(Integer id) {
        keyById.remove(id);
        T removed = valueById.remove(id);
        idByValue.remove(removed);
        return removed;
    }

    /** 清空这张表的内部 id 表与别名（上游在数据包重载与关闭时调）。 */
    @Override
    public void clear() {
        valueById.clear();
        keyById.clear();
        idByValue.clear();
        idByKey.clear();
        aliases.clear();
    }

    /** 上游 {@code freeze()}：注册结束后锁表，之后的 {@link #register} 被拒绝。 */
    public void freeze() {
        locked = true;
    }

    /** 上游 {@code unfreeze()}：重载时解锁。 */
    public void unfreeze() {
        locked = false;
    }

    /** 上游 {@code isLocked()}。 */
    @Override
    public boolean isLocked() {
        return locked;
    }

    /** {@link ILockableRegistry#lock()}：与 {@link #freeze()} 同一件事（上游两者都指向同一把锁）。 */
    @Override
    public void lock() {
        locked = true;
    }

    /**
     * 「键 → 序号」的导出（<b>非上游成员</b>）：内部 id 表摊平，不需要引擎。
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

    // ---- 引擎件：声明并抛（见类注释。）----

    /** 未实现：上游 {@code write()} 把整张快照序列化成 NBT，需要引擎的快照件。返回类型 {@code CompoundTag}。 */
    public class_2487 write() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#write 需要引擎快照（Snapshot）的序列化，宿主尚未实现");
    }

    /** 未实现：要一张 codec 表。返回类型按上游声明为 {@code Codec<V>}，不写成 {@code Object}。 */
    public Codec<T> getCodec() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getCodec 需要注册表引擎的 codec 表，宿主尚未实现");
    }

    /** 未实现：要 {@code Holder} 委托表（内部路径登记项有键可算，原版项要 Holder 表）。 */
    public Optional<class_6880<T>> getHolder(class_5321<T> key) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getHolder 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：要 {@code Holder} 委托表。 */
    public Optional<class_6880<T>> getHolder(class_2960 location) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getHolder 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：要 {@code Holder} 委托表。 */
    public Optional<class_6880<T>> getHolder(T value) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getHolder 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：上游的附加数据槽（不在 {@link IForgeRegistryInternal} 的三个成员里，故不标 {@code @Override}）。 */
    public <S> S getSlaveMap(class_2960 name, Class<S> type) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getSlaveMap(" + name + ") 需要引擎的附加数据槽，宿主尚未实现");
    }

    /** 未实现：上游的附加数据槽。 */
    @Override
    public void setSlaveMap(class_2960 name, Object obj) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#setSlaveMap(" + name + ") 需要引擎的附加数据槽，宿主尚未实现");
    }

    /** 未实现：冻结编目（上游在注册结束时调）。 */
    public void bake() {
        throw new UnsupportedOperationException(
                "ForgeRegistry#bake 需要编目冻结流程，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public Optional<class_6880.class_6881<T>> getDelegate(class_5321<T> rkey) {
        throw new UnsupportedOperationException("ForgeRegistry#getDelegate 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public Optional<class_6880.class_6881<T>> getDelegate(class_2960 key) {
        throw new UnsupportedOperationException("ForgeRegistry#getDelegate 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public Optional<class_6880.class_6881<T>> getDelegate(T value) {
        throw new UnsupportedOperationException("ForgeRegistry#getDelegate 需要 Holder 委托表，宿主尚未实现");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public class_6880.class_6883<T> getDelegateOrThrow(class_5321<T> rkey) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getDelegateOrThrow 需要 Holder 委托表，宿主尚未实现；不编一个委托对象冒充");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public class_6880.class_6883<T> getDelegateOrThrow(class_2960 key) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#getDelegateOrThrow 需要 Holder 委托表，宿主尚未实现；不编一个委托对象冒充");
    }

    /** 未实现：{@code Holder} 委托表。 */
    public class_6880.class_6883<T> getDelegateOrThrow(T value) {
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
                        Object2IntMap<class_2960> idToKey, Map<Integer, T> keyToValue,
                        ForgeRegistry<T> callback, class_2960 defaultKey) {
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
    public <U> DataResult<U> encode(T input, DynamicOps<U> ops, U prefix) {
        throw new UnsupportedOperationException(
                "ForgeRegistry#encode 需要注册表 codec 表，宿主尚未实现");
    }

    /** 未实现：上游的 codec 解码一半。返回类型按上游是 {@code DataResult<Pair<V, T>>}。 */
    public <U> DataResult<Pair<T, U>> decode(DynamicOps<U> ops, U input) {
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
        return "ForgeRegistry[" + this.registryName + "]";
    }

    /** 内部 id 表优先、原版注册表兜底的唯一取值入口（{@link #getValue} 与 {@link #remove} 共用）。 */
    private T valueOf(class_2960 key) {
        Integer localId = idByKey.get(key.toString());
        if (localId != null) {
            return valueById.get(localId);
        }
        @SuppressWarnings("unchecked")
        T value = (T) RegistryBridge.valueOf(this.registryName, key.method_12836(), key.method_12832())
                .orElse(null);
        return value;
    }

    private class_5321<T> resourceKeyOf(class_2960 location) {
        @SuppressWarnings("unchecked")
        class_5321<? extends class_2378<T>> registryKey =
                (class_5321<? extends class_2378<T>>) (class_5321<?>) getRegistryKey();
        return class_5321.method_29179(registryKey, location);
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

    private void requireUnlocked(String what) {
        if (locked) {
            throw new IllegalStateException("ForgeRegistry[" + registryName + "] 已上锁（freeze 之后不接受新注册项）："
                    + what);
        }
    }

    private String namespace() {
        return namespaceOf(this.registryName);
    }

    private String path() {
        return pathOf(this.registryName);
    }

    private static String namespaceOf(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("注册表名必须是 namespace:path，收到: " + key);
        }
        return key.substring(0, colon);
    }

    private static String pathOf(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            throw new IllegalArgumentException("注册表名必须是 namespace:path，收到: " + key);
        }
        return key.substring(colon + 1);
    }
}
