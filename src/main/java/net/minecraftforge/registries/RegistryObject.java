package net.minecraftforge.registries;

import dev.unimute.host.RegistryBridge;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6880;

/**
 * 一个注册项的活句柄（对标 Forge 1.20.1 的 {@code net.minecraftforge.registries.RegistryObject}，
 * 上游源码 {@code MCForge-1.20.1/src/main/java/net/minecraftforge/registries/RegistryObject.java}）。
 *
 * <p>「活」的判据是上游语义：{@link #get()} 在项还没真正落进注册表时**抛 {@link NullPointerException}**，
 * {@link #isPresent()} 此时为 {@code false}。返回 {@code null} 装作成功是不允许的——模组正是按
 * {@code isPresent()} 与 {@code get()} 分叉的，假值会让它在错误的时机拿到一位空对象，然后在别处炸掉，
 * 现场看不到任何与我们有关的证据。
 *
 * <p><b>已实现（逐条对上游成员）</b>：{@code get()}:177、{@code getId()}:263、{@code getKey()}:275、
 * {@code stream()}:280、{@code isPresent()}:289、{@code ifPresent}:301、{@code filter}:317、{@code map}:340、
 * {@code flatMap}:366、{@code lazyMap}:390、{@code orElse}:402、{@code orElseGet}:416、{@code orElseThrow}:436、
 * {@code getHolder()}:455、{@code equals}:461、{@code hashCode}:471、四个 {@code create} 与两个
 * {@code createOptional} 工厂:42/61/81/101/121，以及上游继承的 {@code Supplier<T>}:24。
 *
 * <p><b>已实现（后续批次补齐的两位）</b>：{@link #getHolder()} 与由 {@code DeferredRegister} 登记的句柄的
 * {@link #getKey()}。前者读原版注册表自身 {@code method_40264(ResourceKey)} 的 Holder（不是
 * {@code Holder.direct} 造的替身）；后者靠 {@code DeferredRegister} 建句柄时一并带进来的注册表名
 * （按表建的从实例读、按 {@code ResourceKey} 建的从键上读 {@code method_41185}）。
 *
 * <p><b>未实现</b>（按「宁可不声明也不编假值」的口径，显式抛出并说明缺的那一块）：目前没有——
 * 句柄既没有注册表名也读不出注册表键时（只有 {@code DeferredRegister.create(null, …)} 这种形态），
 * {@link #getKey()} 抛 {@link UnsupportedOperationException} 而不是编一个注册表名。
 *
 * <p><b>与上游形态的差异（不是缺口，写在明面上）</b>：
 * <ol>
 *   <li>上游把值缓存进 {@code value} 字段、靠 {@code ObjectHolderRegistry} 的回调刷新；我们**每次现查**
 *       {@code RegistryBridge}，因此不存在「句柄里的值比注册表旧」这一档。</li>
 *   <li>因此上游「注册表不存在就在校验阶段抛 {@code IllegalStateException}」的要求，落在**读的那一刻**
 *       （{@code get()}/{@code isPresent()}/{@code getKey()}），不写 {@code optionalRegistry=true} 的句柄
 *       不做这条校验——与上游 {@code create} 和 {@code createOptional} 的区分一致。错误消息沿用上游句式。</li>
 *   <li>{@code equals}/{@code hashCode} 比的是注册名（{@code namespace:path}）：上游还比 {@code key} 身份
 *       （等价于「同一张表 + 同一个名字」），而 {@code DeferredRegister} 登记的句柄不携带注册表名，
 *       比进去只能靠猜。名字相同、表不同的两个对象在这里相等，上游不等——这一处差距由上面的
 *       {@code getKey()} 缺口同源，等句柄拿到注册表名后一起收回。</li>
 * </ol>
 *
 * <p>落地状态不在这里维护：{@code dev.unimute.host.RegistryBridge} 是唯一知道「哪些项真的进了原版注册表」的一方，
 * 本类只按句柄去问它。这样「有句柄」与「落地了」不会各算一遍。
 *
 * @param <T> 注册值类型
 */
public final class RegistryObject<T> implements Supplier<T> {

    /** 空对象（上游:126 的 {@code EMPTY}）：没有名字、没有句柄，读什么都缺席。 */
    private static final RegistryObject<?> EMPTY = new RegistryObject<>();

    private final String namespace;
    private final String path;
    /** 注册桥的句柄；{@code 0} 表示这个对象不走桥（{@code create} 系列与空对象）。 */
    private final long handle;
    /** 目标注册表的名字（{@code minecraft:item} 这类）；只有 {@code create} 系列能给出。 */
    private final String registryName;
    /** 目标注册表的实例（上游 {@code create(ResourceLocation, IForgeRegistry)} 的那条路）；可为空。 */
    private final IForgeRegistry<?> registry;
    /** 调用上下文里声明的 modid（上游用它拼 {@code Unable to find registry ... for mod "X"}）。 */
    private final String modId;
    /** 上游 {@code createOptional} 的语义：表不存在时保持缺席，不抛。 */
    private final boolean optionalRegistry;

    /**
     * 延迟登记路径的入口（由 {@code DeferredRegister.register(String, Supplier)} 调用）。
     *
     * <p>句柄只回答「我落地了吗」，注册表身份由 {@code DeferredRegister} 一并带进来（它能从自己那张表
     * 或注册表键上读出来）——{@code resourceKey} 与 {@code getHolder()} 都靠它。
     *
     * @param registryName 目标注册表的名字（{@code minecraft:item}）；算不出来时为 {@code null}，
     *                     此时 {@link #getKey()} 显式抛而不是编一个注册表名
     */
    RegistryObject(String namespace, String path, long handle, String registryName) {
        this(
                Objects.requireNonNull(namespace, "namespace"),
                Objects.requireNonNull(path, "path"),
                handle,
                registryName,
                null,
                null,
                true);
    }

    private RegistryObject(
            String namespace,
            String path,
            long handle,
            String registryName,
            IForgeRegistry<?> registry,
            String modId,
            boolean optionalRegistry) {
        this.namespace = namespace;
        this.path = path;
        this.handle = handle;
        this.registryName = registryName;
        this.registry = registry;
        this.modId = modId;
        this.optionalRegistry = optionalRegistry;
    }

    private RegistryObject() {
        this(null, null, 0L, null, null, null, true);
    }

    /**
     * 上游:42——按「名字 + Forge 注册表实例」建句柄。
     *
     * <p>注册表身份从实例自身读（{@code IForgeRegistry#getRegistryName()}），值在被读的那一刻现查原版注册表，
     * 与上游 {@code updateReference} 的效果一致（只是没有缓存字段）。上游这条重载不加「表必须存在」的校验
     * ——表里没有这条就保持缺席——所以这里同样不做校验（{@code optionalRegistry=true}）。
     *
     * @throws IllegalArgumentException {@code registry} 为 null（上游同一句话）
     */
    public static <T, U extends T> RegistryObject<U> create(class_2960 name, IForgeRegistry<T> registry) {
        IForgeRegistry<T> table = Optional.ofNullable(registry)
                .orElseThrow(() -> new IllegalArgumentException("Invalid registry argument, must not be null"));
        return new RegistryObject<>(name.method_12836(), name.method_12832(), 0L, null, table, null, true);
    }

    /**
     * 上游:61——按「名字 + 注册表键」建句柄；表不存在时在读取那一刻抛（上游在
     * {@code ObjectHolderRegistry} 校验阶段抛同一句话）。
     */
    public static <T, U extends T> RegistryObject<U> create(
            class_2960 name, class_5321<? extends class_2378<T>> registryKey, String modid) {
        return new RegistryObject<>(
                name.method_12836(), name.method_12832(), 0L, registryKey.method_29177().toString(), null, modid, false);
    }

    /** 上游:81——同 {@link #create(class_2960, class_5321, String)}，但表不存在时保持缺席、不抛。 */
    public static <T, U extends T> RegistryObject<U> createOptional(
            class_2960 name, class_5321<? extends class_2378<T>> registryKey, String modid) {
        return new RegistryObject<>(
                name.method_12836(), name.method_12832(), 0L, registryKey.method_29177().toString(), null, modid, true);
    }

    /** 上游:101——按「名字 + 注册表名」建句柄；表不存在时在读取那一刻抛。 */
    public static <T, U extends T> RegistryObject<U> create(
            class_2960 name, class_2960 registryName, String modid) {
        return new RegistryObject<>(
                name.method_12836(), name.method_12832(), 0L, registryName.toString(), null, modid, false);
    }

    /** 上游:121——同 {@link #create(class_2960, class_2960, String)}，但表不存在时保持缺席、不抛。 */
    public static <T, U extends T> RegistryObject<U> createOptional(
            class_2960 name, class_2960 registryName, String modid) {
        return new RegistryObject<>(
                name.method_12836(), name.method_12832(), 0L, registryName.toString(), null, modid, true);
    }

    /** 上游:128——空对象共用一个实例：缺席是同一个缺席，不每处造一个新的。 */
    private static <T> RegistryObject<T> empty() {
        @SuppressWarnings("unchecked")
        RegistryObject<T> empty = (RegistryObject<T>) EMPTY;
        return empty;
    }

    /**
     * 注册值（上游:177）；还没落地时按上游语义抛 {@link NullPointerException}。
     *
     * @throws NullPointerException      这个项还没进注册表
     * @throws IllegalStateException     由非 optional 的 {@code create(...)} 构造，但目标注册表不存在
     */
    @Override
    public T get() {
        T value = value().orElse(null);
        Objects.requireNonNull(value, () -> "Registry Object not present: " + name());
        return value;
    }

    /**
     * 注册名 {@code namespace:path}（上游:263）；空对象给 {@code null}（上游的 {@code name} 此时就是 null）。
     *
     * <p>上游返回 {@code ResourceLocation}；这里直接构造原版类型，因此调用方拿到的是原版对象，
     * 不是我们拼的字符串。
     */
    public class_2960 getId() {
        return namespace == null ? null : new class_2960(namespace, path);
    }

    /**
     * 指向「这张表 + 这个注册名」的 {@code ResourceKey}（上游:275）；只有空对象给 {@code null}。
     *
     * <p>注册表身份的三条来源都收敛到 {@link #registryId()}：{@code create(name, IForgeRegistry)} 从实例读、
     * 两条按键建的从名字/键读、{@code DeferredRegister} 登记的句柄由 {@code DeferredRegister} 建句柄时一并带进来。
     * 三条来源都给不出来时（只有 {@code DeferredRegister.create(null, …)} 这种形态）**抛**而不是给一个
     * {@code null}：编一个注册表名会让模组拿到一个指向错误表的键，那比缺席更难查。
     */
    @SuppressWarnings("unchecked")
    public class_5321<T> getKey() {
        return Optional.ofNullable(namespace)
                .map(name -> (class_5321<T>) RegistryBridge.resourceKeyOf(
                        registryId(), RegistryBridge.identifierOf(namespace, path)))
                .orElse(null);
    }

    /** 上游:280——有值就一条流的单元素流，没值就空流。 */
    public Stream<T> stream() {
        return value().stream();
    }

    /** 是否真的进了注册表（上游:289）。 */
    public boolean isPresent() {
        return value().isPresent();
    }

    /**
     * 上游:301——有值就把值交给 {@code consumer}。
     *
     * @throws NullPointerException 有值而 {@code consumer} 为 null（上游只在这一种情形下抛，缺席时不碰 consumer）
     */
    public void ifPresent(Consumer<? super T> consumer) {
        if (isPresent()) {
            consumer.accept(get());
        }
    }

    /**
     * 上游:317——有值且过得了 {@code predicate} 就给 {@code this}，否则给空对象；本来就缺席则原样返回。
     *
     * @throws NullPointerException {@code predicate} 为 null
     */
    public RegistryObject<T> filter(Predicate<? super T> predicate) {
        Objects.requireNonNull(predicate);
        if (!isPresent()) {
            return this;
        }
        return predicate.test(get()) ? this : empty();
    }

    /**
     * 上游:340——有值就把映射结果装进 {@code Optional}；映射返回 {@code null} 时为空。
     *
     * @throws NullPointerException {@code mapper} 为 null
     */
    public <U> Optional<U> map(Function<? super T, ? extends U> mapper) {
        Objects.requireNonNull(mapper);
        return value().map(mapper);
    }

    /**
     * 上游:366——映射函数自己就返回 {@code Optional}，不再多包一层。
     *
     * @throws NullPointerException {@code mapper} 为 null，或它返回 null
     */
    public <U> Optional<U> flatMap(Function<? super T, Optional<U>> mapper) {
        Objects.requireNonNull(mapper);
        return value().flatMap(value -> Objects.requireNonNull(mapper.apply(value)));
    }

    /**
     * 上游:390——惰性映射：取回供应者之后才求值；缺席时供应者给 {@code null}（上游同样如此）。
     *
     * @throws NullPointerException {@code mapper} 为 null
     */
    public <U> Supplier<U> lazyMap(Function<? super T, ? extends U> mapper) {
        Objects.requireNonNull(mapper);
        return () -> isPresent() ? mapper.apply(get()) : null;
    }

    /** 上游:402——有值给值，否则给 {@code other}（{@code other} 可以是 null）。 */
    public T orElse(T other) {
        return value().orElse(other);
    }

    /** 上游:416——有值给值，否则调 {@code other} 取值。 */
    public T orElseGet(Supplier<? extends T> other) {
        return value().orElseGet(other);
    }

    /**
     * 上游:436——有值给值，否则抛 {@code exceptionSupplier} 造出来的异常。
     *
     * @throws X 没有值的时候
     */
    public <X extends Throwable> T orElseThrow(Supplier<? extends X> exceptionSupplier) throws X {
        return value().orElseThrow(exceptionSupplier);
    }

    /**
     * 上游:455 的 {@code Optional<Holder<T>>}——这条记录在<b>目标注册表</b>里的 Holder。
     *
     * <p>数据源与 {@code IForgeRegistry#getHolder(ResourceKey)} 同一个：原版注册表自己的
     * {@code method_40264(ResourceKey)}（{@code Registry#getHolder}）。所以模组拿到的是注册表里那条记录<b>同一个</b>
     * {@code Holder.Reference}，不是 {@code Holder.direct(value)} 造出来的另一个对象——后者会让判等与
     * {@code unwrap()} 分支走错。
     *
     * <p>缺席的三种情形都回 {@code Optional.empty()}（上游同样如此）：项还没落地、目标注册表不存在、
     * 注册表里没有这条记录。
     *
     * @throws UnsupportedOperationException 句柄既没带注册表名也读不出注册表键（{@code DeferredRegister.create(null, …)} 这类），
     *                                       此时算不出该问哪张表——抛而不是猜
     */
    @SuppressWarnings("unchecked")
    public Optional<class_6880<T>> getHolder() {
        Optional<T> landed = value();
        if (landed.isEmpty()) {
            return Optional.empty();
        }
        class_5321<T> key = getKey();
        return RegistryBridge.registryByName(registryId())
                .flatMap(registry -> ((class_2378<T>) registry).method_40264(key));
    }

    /**
     * 上游:461——相等判据是注册名（{@code namespace:path}）。上游还比 {@code key} 身份，我们比不了
     * 不带注册表名的句柄，原因写在类 javadoc 的差异一节。
     */
    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof RegistryObject<?> other)) {
            return false;
        }
        return Objects.equals(namespace, other.namespace) && Objects.equals(path, other.path);
    }

    /** 上游:471——与 {@link #equals(Object)} 同一个判据（注册名）。 */
    @Override
    public int hashCode() {
        return Objects.hash(namespace, path);
    }

    @Override
    public String toString() {
        return namespace == null ? "RegistryObject[empty]" : "RegistryObject[" + namespace + ":" + path + "]";
    }

    /**
     * 折成「落地值或缺席」的唯一入口：句柄路径问注册桥，{@code create} 路径现查目标注册表，空对象恒缺席。
     *
     * <p>三条路都收敛到这个 {@code Optional}，{@link #get()} 的 NPE 才有唯一的产生点——
     * 两处各判一次会出现「isPresent 说 false、get 却有值」这种自相矛盾。
     */
    @SuppressWarnings("unchecked")
    private Optional<T> value() {
        return (Optional<T>) landed();
    }

    private Optional<Object> landed() {
        if (handle != 0L) {
            return RegistryBridge.landedValue(handle);
        }
        return Optional.ofNullable(namespace).flatMap(name -> landedInRegistry());
    }

    private Optional<Object> landedInRegistry() {
        String registryId = registryId();
        boolean registryExists = RegistryBridge.registryByName(registryId).isPresent();
        if (!optionalRegistry && !registryExists) {
            throw new IllegalStateException("Unable to find registry with key " + registryId + " for mod \""
                    + modId + "\": 这一次运行里没有这张表（上游在 ObjectHolderRegistry 校验阶段抛同一句，"
                    + "我们落在读取这一刻）");
        }
        return registryExists ? RegistryBridge.valueOf(registryId, namespace, path) : Optional.empty();
    }

    /**
     * 目标注册表的名字：{@code create(name, ResourceLocation, modid)} 直接给；{@code create(name, IForgeRegistry)}
     * 从实例自身读。两条都给不出来时（{@code DeferredRegister} 登记的句柄）**未实现**，抛而不是猜。
     */
    private String registryId() {
        return Optional.ofNullable(registryName)
                .or(() -> Optional.ofNullable(registry)
                        .map(table -> Objects.requireNonNull(
                                        table.getRegistryName(), "IForgeRegistry.getRegistryName()")
                                .toString()))
                .orElseThrow(() -> new UnsupportedOperationException(
                        "算不出注册表身份：这个 RegistryObject 建的时候既没带注册表名、也没有可用的注册表实例"
                                + "（注册名 " + name() + "）；上游此时从注册表键上读，我们这边连键都没有，"
                                + "因此抛而不是编一个注册表名"));
    }

    /** 上游错误消息里的 {@code this.name}：空对象按上游给 {@code null}。 */
    private String name() {
        return namespace == null ? "null" : namespace + ":" + path;
    }
}
