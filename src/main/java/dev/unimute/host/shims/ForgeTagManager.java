package dev.unimute.host.shims;

import dev.unimute.host.RegistryBridge;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.class_2960;
import net.minecraft.class_5819;
import net.minecraft.class_6862;
import net.minecraftforge.registries.tags.ITag;
import net.minecraftforge.registries.tags.ITagManager;
import net.minecraftforge.registries.tags.IReverseTag;

/**
 * {@code IForgeRegistry#tags()} 的实现：把「这张表有哪些标签、每个标签里有什么」接到这一次运行的
 * 原版注册表上，而不是编一份出来。
 *
 * <p><b>为什么标签必须来自原版注册表</b>：标签是数据包绑定的，值的身份也是原版注册表的对象身份。
 * 我们自己另建一张标签表，就会出现「{@code getTag(...).contains(item)} 对我注册进去的那个 item 说 false」——
 * 那是静默错，比崩更贵。
 *
 * <p><b>三种形态都如实回答</b>：
 * <ol>
 *   <li>表里有这个标签且已绑定 → 真内容，{@link ITag#isBound()} 为真；</li>
 *   <li>表里没有这个标签（或还没绑定）→ 空标签，{@code isBound()} 为假，上游同样如此；</li>
 *   <li>这张表本身不存在 / 宿主没挂上 → {@link RegistryBridge} 带码抛，消息里写着表名、被查的键和原因，
 *       同时台账里留一条（同一次运行同一组只记一条）。</li>
 * </ol>
 *
 * <p><b>同一个键给同一个实例</b>：上游保证 {@code getTag} 对同一键总是返回同一个 {@code ITag}，
 * 模组会把它存进字段。所以这里按标签键缓存，{@link #addOptionalTagDefaults} 会作废对应缓存，
 * 让下一次查询带上新默认值。
 */
public final class ForgeTagManager implements ITagManager<Object> {

    private final String registryName;

    /** 标签键 → 标签实例：上游「同一个键同一个实例」的保证靠这一格。 */
    private final Map<Object, ForgeTag> tags = new LinkedHashMap<>();

    /** 标签键 → 数据包没给这个标签时的默认值（上游 {@code addOptionalTagDefaults} 的语义）。 */
    private final Map<Object, List<Supplier<?>>> defaults = new LinkedHashMap<>();

    private ForgeTagManager(String registryName) {
        this.registryName = Objects.requireNonNull(registryName, "registryName");
    }

    /** 一张表的标签管理器；句柄自己缓存它，所以 {@code ForgeRegistries.ITEMS.tags()} 两次拿到同一个。 */
    public static ForgeTagManager of(String registryName) {
        return new ForgeTagManager(registryName);
    }

    @Override
    public ITag<Object> getTag(class_6862<Object> name) {
        Objects.requireNonNull(name, "name");
        synchronized (tags) {
            ForgeTag tag = tags.get(name);
            if (tag == null) {
                tag = new ForgeTag(name);
                tags.put(name, tag);
            }
            return tag;
        }
    }

    @Override
    public Optional<IReverseTag<Object>> getReverseTag(Object value) {
        Objects.requireNonNull(value, "value");
        if (!containsValue(value)) {
            return Optional.empty();
        }
        List<class_6862<Object>> keys = new ArrayList<>();
        for (class_6862<Object> key : boundTagKeys()) {
            if (getTag(key).contains(value)) {
                keys.add(key);
            }
        }
        return Optional.of(new ForgeReverseTag(keys));
    }

    @Override
    public boolean isKnownTagName(class_6862<Object> name) {
        Objects.requireNonNull(name, "name");
        return boundTagKeys().contains(name) || synchronizedDefaults().containsKey(name);
    }

    @Override
    public Stream<ITag<Object>> stream() {
        return knownTagKeys().stream().map(this::getTag);
    }

    @Override
    public Stream<class_6862<Object>> getTagNames() {
        return knownTagKeys().stream();
    }

    @Override
    public class_6862<Object> createTagKey(class_2960 location) {
        Objects.requireNonNull(location, "location");
        @SuppressWarnings("unchecked")
        class_6862<Object> key = (class_6862<Object>) RegistryBridge.tagKeyOf(registryName, location);
        return key;
    }

    @Override
    public class_6862<Object> createOptionalTagKey(
            class_2960 location, Set<? extends Supplier<Object>> tagDefaults) {
        class_6862<Object> key = createTagKey(location);
        addOptionalTagDefaults(key, tagDefaults);
        return key;
    }

    @Override
    public void addOptionalTagDefaults(class_6862<Object> name, Set<? extends Supplier<Object>> tagDefaults) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(tagDefaults, "tagDefaults");
        synchronized (defaults) {
            defaults.put(name, List.copyOf(tagDefaults));
        }
        synchronized (tags) {
            tags.remove(name);
        }
    }

    @Override
    public Iterator<ITag<Object>> iterator() {
        return stream().iterator();
    }

    /** 原版注册表里已绑定的标签键（这一次运行的真实内容）。 */
    @SuppressWarnings("unchecked")
    private Set<class_6862<Object>> boundTagKeys() {
        Set<class_6862<Object>> keys = new LinkedHashSet<>();
        for (Object raw : RegistryBridge.tagNamesOf(registryName)) {
            keys.add((class_6862<Object>) raw);
        }
        return keys;
    }

    /** 已绑定 + 只由我们这边登记了默认值的标签键：{@code isKnownTagName}/{@code stream} 的答案面。 */
    private Set<class_6862<Object>> knownTagKeys() {
        Set<class_6862<Object>> keys = new LinkedHashSet<>(boundTagKeys());
        for (Object key : synchronizedDefaults().keySet()) {
            @SuppressWarnings("unchecked")
            class_6862<Object> tagKey = (class_6862<Object>) key;
            keys.add(tagKey);
        }
        return keys;
    }

    private Map<Object, List<Supplier<?>>> synchronizedDefaults() {
        synchronized (defaults) {
            return Map.copyOf(defaults);
        }
    }

    /** 这个值在不在本表里：反向标签只对表里的值有意义（上游 {@code Optional.empty()} 那一支）。 */
    private boolean containsValue(Object value) {
        for (Object candidate : RegistryBridge.entriesOf(registryName)) {
            Map.Entry<?, ?> entry = (Map.Entry<?, ?>) candidate;
            if (entry.getValue() == value) {
                return true;
            }
        }
        return false;
    }

    /** 一个标签：内容来自原版持有者集合，未绑定时为空（并把 {@code isBound()} 如实报成 false）。 */
    private final class ForgeTag implements ITag<Object> {

        private final class_6862<Object> key;

        private ForgeTag(class_6862<Object> key) {
            this.key = key;
        }

        @Override
        public class_6862<Object> getKey() {
            return key;
        }

        @Override
        public Stream<Object> stream() {
            return values().stream();
        }

        @Override
        public boolean isEmpty() {
            return values().isEmpty();
        }

        @Override
        public int size() {
            return values().size();
        }

        @Override
        public boolean contains(Object value) {
            for (Object candidate : values()) {
                if (candidate == value) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public Optional<Object> getRandomElement(class_5819 random) {
            Objects.requireNonNull(random, "random");
            return RegistryBridge.tagRandomValue(registryName, key, random);
        }

        @Override
        public boolean isBound() {
            return RegistryBridge.tagOf(registryName, key).isPresent();
        }

        @Override
        public Iterator<Object> iterator() {
            return values().iterator();
        }

        /**
         * 标签内容：绑定了就用绑定的那份（含「绑定成空」）；没绑定但有默认值就用默认值
         * （上游「数据包没给这个标签时用默认值」的语义）；两者都没有就是空。
         */
        private List<Object> values() {
            Optional<Object> bound = RegistryBridge.tagOf(registryName, key);
            if (bound.isPresent()) {
                return RegistryBridge.tagValues(bound.get());
            }
            // 没有默认值时给空表：用 Optional 链表达「这一格不存在」，不写 null 守卫。
            return java.util.Optional.ofNullable(synchronizedDefaults().get(key))
                    .map(registered -> {
                        List<Object> resolved = new ArrayList<>(registered.size());
                        for (Supplier<?> supplier : registered) {
                            resolved.add(supplier.get());
                        }
                        return Collections.unmodifiableList(resolved);
                    })
                    .orElseGet(List::of);
        }

        @Override
        public String toString() {
            return "ForgeTag[" + key + " bound=" + isBound() + " size=" + size() + "]";
        }
    }

    /** 「这个值落在哪些标签里」：由当次绑定状态现算，不跨数据包重载缓存（上游的要求）。 */
    private static final class ForgeReverseTag implements IReverseTag<Object> {

        private final List<class_6862<Object>> keys;

        private ForgeReverseTag(List<class_6862<Object>> keys) {
            this.keys = List.copyOf(keys);
        }

        @Override
        public Stream<class_6862<Object>> getTagKeys() {
            return keys.stream();
        }

        @Override
        public boolean containsTag(class_6862<Object> key) {
            return keys.contains(key);
        }
    }

    @Override
    public String toString() {
        return "ForgeTagManager[" + registryName + "]";
    }
}
