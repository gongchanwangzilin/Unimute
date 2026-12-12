package net.minecraftforge.registries;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraftforge.eventbus.api.Event;

/**
 * 「这个存档里引用的注册项在当前表里找不到」事件（对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.registries.MissingMappingsEvent}，公开面逐条按 {@code javap -p -s} 对齐）。
 *
 * <p>模组在 {@code getMappings(ForgeRegistries.Keys.ITEMS, modid)} 里逐条决定缺项怎么办：
 * {@code ignore()} / {@code warn()} / {@code fail()} / {@code remap(新值)}。这几条决策在<b>上游</b>由
 * {@code GameData.processMissing} 消费（改 id 映射表、决定这条缺项是警告还是拒绝）。
 *
 * <p><b>我们的状态，写在明面上</b>：我们没有「读存档、比对 id 映射表、发现缺项」这条管线，所以这个事件
 * 我们<b>从不产生</b>；本类型存在是为了两件真实的事：①模组字节码里带着它的类型与成员，没有就是
 * {@code NoSuchClassError}/{@code NoSuchMethodError}；②一旦将来接上缺项检测，订阅面已经在。决策
 * （{@link Mapping#remap(Object)} 等）会被记录在 {@link Mapping} 上，但当前没有消费者——不要把它当成
 * 「已经生效」。
 *
 * <p>{@link #getMappings(class_5321, String)} 的判据照上游字节码：先把入参键与<strong>本事件的键做引用比较</strong>
 * （{@code if_acmpne}），不等就给空表；相等再按注册名的命名空间过滤。所以传一个「内容相同但不是同一个
 * {@code ResourceKey} 实例」的键会得到空表——那是上游的形态，我们不改。
 */
public class MissingMappingsEvent extends Event {

    private final class_5321<? extends class_2378<?>> key;

    private final IForgeRegistry<?> registry;

    private final List<Mapping<?>> mappings;

    public MissingMappingsEvent(class_5321<? extends class_2378<?>> key, IForgeRegistry<?> registry,
            Collection<Mapping<?>> mappings) {
        this.key = Objects.requireNonNull(key, "key");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.mappings = List.copyOf(mappings);
    }

    /** 这张表的注册表键（上游:同名字段）。 */
    public class_5321<? extends class_2378<?>> getKey() {
        return this.key;
    }

    /** 缺项所在的那张表。 */
    public IForgeRegistry<?> getRegistry() {
        return this.registry;
    }

    /**
     * 某个模组在这张表里的缺项（上游：入参键与本事件的键做引用比较，不等给空表）。
     *
     * @param key   要问的注册表键；必须是<b>同一个实例</b>（见类文档）
     * @param modId 缺项的命名空间
     */
    @SuppressWarnings("unchecked")
    public <T> List<Mapping<T>> getMappings(class_5321<? extends class_2378<T>> key, String modId) {
        Objects.requireNonNull(modId, "modId");
        if (key != this.key) {
            return List.of();
        }
        List<Mapping<T>> result = new ArrayList<>();
        for (Mapping<?> mapping : this.mappings) {
            if (modId.equals(mapping.key.method_12836())) {
                result.add((Mapping<T>) mapping);
            }
        }
        return List.copyOf(result);
    }

    /** 这张表里的全部缺项（上游：键不等给空表）。 */
    @SuppressWarnings("unchecked")
    public <T> List<Mapping<T>> getAllMappings(class_5321<? extends class_2378<T>> key) {
        if (key != this.key) {
            return List.of();
        }
        List<Mapping<T>> result = new ArrayList<>();
        for (Mapping<?> mapping : this.mappings) {
            result.add((Mapping<T>) mapping);
        }
        return List.copyOf(result);
    }

    /** 一个缺项，以及模组对它的处置（上游嵌套类 {@code MissingMappingsEvent$Mapping}）。 */
    public static class Mapping<T> implements Comparable<Mapping<T>> {

        private final IForgeRegistry<T> registry;

        private final IForgeRegistry<T> pool;

        final class_2960 key;

        final int id;

        Action action = Action.DEFAULT;

        T target;

        public Mapping(IForgeRegistry<T> registry, IForgeRegistry<T> pool, class_2960 key, int id) {
            this.registry = Objects.requireNonNull(registry, "registry");
            this.pool = Objects.requireNonNull(pool, "pool");
            this.key = Objects.requireNonNull(key, "key");
            this.id = id;
        }

        /** 上游：把这条缺项记成「忽略」，不警告、不拒绝。 */
        public void ignore() {
            this.action = Action.IGNORE;
        }

        /** 上游：记成「警告一条」，继续加载。 */
        public void warn() {
            this.action = Action.WARN;
        }

        /** 上游：记成「拒绝」，这一条缺失让整个制品不合法。 */
        public void fail() {
            this.action = Action.FAIL;
        }

        /**
         * 上游：把缺项重映射到表里已有的另一个值。
         *
         * <p>判据照上游：目标不能是 null（{@code NPE}，消息 {@code "Remap target can not be null"}）；
         * 目标必须已经在这张表里（否则 {@code IllegalArgumentException}，
         * 消息 {@code "The specified entry %s hasn't been registered in registry yet."}）。
         */
        public void remap(T value) {
            Objects.requireNonNull(value, "Remap target can not be null");
            if (this.pool.getKey(value) == null) {
                throw new IllegalArgumentException(String.format(java.util.Locale.ENGLISH,
                        "The specified entry %s hasn't been registered in registry yet.", value));
            }
            this.action = Action.REMAP;
            this.target = value;
        }

        /** 缺项所在的那张表。 */
        public IForgeRegistry<T> getRegistry() {
            return this.registry;
        }

        /** 缺项的注册名。 */
        public class_2960 getKey() {
            return this.key;
        }

        /** 缺项原先占的数字 id。 */
        public int getId() {
            return this.id;
        }

        /**
         * 上游：先比表名、再比缺项名。
         *
         * <p>与上游的差异只有一处：上游用 {@code ResourceLocation#compareNamespaced}（先命名空间、再路径），
         * 我们比 {@code toString()}（整串，即 {@code namespace:path}）。它只影响诊断里的排序顺序，
         * 不影响任何判定；我们把这条写出来，因为它确实不是逐字节相同。
         */
        @Override
        public int compareTo(Mapping<T> other) {
            int result = this.registry.getRegistryName().toString()
                    .compareTo(other.registry.getRegistryName().toString());
            if (result == 0) {
                result = this.key.toString().compareTo(other.key.toString());
            }
            return result;
        }

        @Override
        public String toString() {
            return "Mapping[" + this.key + " id=" + this.id + " action=" + this.action
                    + (this.target == null ? "" : " target=" + this.target) + "]";
        }
    }

    /** 上游的处置枚举（包内可见，不是模组公开面）。 */
    enum Action {
        DEFAULT,
        IGNORE,
        WARN,
        FAIL,
        REMAP
    }
}
