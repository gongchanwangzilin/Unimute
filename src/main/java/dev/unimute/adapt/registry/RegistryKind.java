package dev.unimute.adapt.registry;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Fabric 注册类 API 的能力白名单：本适配层只承认这 3 个注册表键，以及每个注册表下允许直接
 * {@code new} 出来的注册值类。
 *
 * <p>白名单之外的注册表键、注册值类一律走 {@link RegistryRule#REGISTRY_KEY} /
 * {@link RegistryRule#VALUE} 的未映射结果，不扩白名单、不静默跳过。注册值类按简单名比较
 * （{@code net.minecraft.item.Item} 与 {@code Item} 等价），因此子类（{@code ArmorItem}、
 * {@code SwordItem}、自定义 {@code Block} 子类）默认不在白名单内——这是刻意的：宿主只需要
 * 按基类装载，未登记的构造形态必须由模组侧显式收敛。
 *
 * <p>{@link #whitelist()} 按 Fabric 常量名排序返回不可变映射，保证查找表与遍历顺序无关。
 */
public enum RegistryKind {
    ITEM("minecraft:item", "Registries.ITEM", Set.of("BlockItem", "Item")),
    BLOCK("minecraft:block", "Registries.BLOCK", Set.of("Block")),
    ENTITY_TYPE("minecraft:entity_type", "Registries.ENTITY_TYPE", Set.of("EntityType"));

    private static final Map<String, RegistryKind> WHITELIST = buildWhitelist();

    private final String key;
    private final String fabricConstant;
    private final Set<String> valueClasses;

    RegistryKind(String key, String fabricConstant, Set<String> valueClasses) {
        this.key = key;
        this.fabricConstant = fabricConstant;
        this.valueClasses = Collections.unmodifiableSet(new TreeSet<>(valueClasses));
    }

    /** 规范化后的注册表键，例如 {@code minecraft:item}。 */
    public String key() {
        return key;
    }

    /** Fabric 侧的常量表达式，例如 {@code Registries.ITEM}。 */
    public String fabricConstant() {
        return fabricConstant;
    }

    /** 该注册表允许的注册值类简单名，按字典序排列。 */
    public Set<String> valueClasses() {
        return valueClasses;
    }

    public boolean supportsValueClass(String className) {
        return valueClasses.contains(className);
    }

    /** Fabric 常量表达式 → 注册表种类。白名单外的常量不在映射里。 */
    public static Map<String, RegistryKind> whitelist() {
        return WHITELIST;
    }

    /** 规范化注册表键 → 注册表种类。白名单外的键不在映射里。 */
    public static Map<String, RegistryKind> byKey() {
        Map<String, RegistryKind> byKey = new TreeMap<>();
        for (RegistryKind kind : values()) {
            byKey.put(kind.key, kind);
        }
        return Collections.unmodifiableMap(byKey);
    }

    private static Map<String, RegistryKind> buildWhitelist() {
        Map<String, RegistryKind> byConstant = new TreeMap<>();
        for (RegistryKind kind : values()) {
            byConstant.put(kind.fabricConstant, kind);
        }
        return Collections.unmodifiableMap(byConstant);
    }
}
