package dev.unimute.adapt.registry;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Fabric 注册类 API 的能力白名单：本适配层承认这些注册表键，以及每个注册表下允许直接
 * {@code new} 出来的注册值类。
 *
 * <p>为什么从 3 个扩到 18 个：原来只认 item / block / entity_type，于是模组往声音、粒子、方块实体、
 * 村民职业这些**同样是 {@code Registry.register} 一步到位**的槽位注册时，被记成
 * {@code REGISTRY_SLOT_UNSUPPORTED}——那不是我们不支持那个槽位（运行期的落地路径按注册表自己的键解析，
 * 与槽位无关），是白名单没登记它。缺口台账里这一栏必须归零，否则「我们的债」会一直挂在通过率上。
 *
 * <p>登记口径：键写 Fabric 侧 {@code ResourceKey} 的实际路径；常量写模组字节码里会出现的
 * {@code Registries.X} 表达式（SIMPLE_NAME 形态）；值类写该槽位直接 {@code new} 出来的基类简单名。
 *
 * <p>白名单之外的注册表键、注册值类一律走 {@link RegistryRule#REGISTRY_KEY} /
 * {@link RegistryRule#VALUE} 的未映射结果，不静默跳过。注册值类按简单名比较
 * （{@code net.minecraft.item.Item} 与 {@code Item} 等价），因此子类（{@code ArmorItem}、
 * {@code SwordItem}、自定义 {@code Block} 子类）默认不在白名单内——这是刻意的：宿主只需要
 * 按基类装载，未登记的构造形态必须由模组侧显式收敛。
 *
 * <p>{@link #whitelist()} 按 Fabric 常量名排序返回不可变映射，保证查找表与遍历顺序无关。
 */
public enum RegistryKind {
    ITEM("minecraft:item", "Registries.ITEM", Set.of("BlockItem", "Item")),
    BLOCK("minecraft:block", "Registries.BLOCK", Set.of("Block")),
    ENTITY_TYPE("minecraft:entity_type", "Registries.ENTITY_TYPE", Set.of("EntityType")),
    BLOCK_ENTITY_TYPE("minecraft:block_entity_type", "Registries.BLOCK_ENTITY_TYPE", Set.of("BlockEntityType")),
    SOUND_EVENT("minecraft:sound_event", "Registries.SOUND_EVENT", Set.of("SoundEvent")),
    PARTICLE_TYPE("minecraft:particle_type", "Registries.PARTICLE_TYPE", Set.of("ParticleType")),
    VILLAGER_PROFESSION("minecraft:villager_profession", "Registries.VILLAGER_PROFESSION",
            Set.of("VillagerProfession")),
    POINT_OF_INTEREST_TYPE("minecraft:point_of_interest_type", "Registries.POINT_OF_INTEREST_TYPE",
            Set.of("PoiType")),
    MENU("minecraft:menu", "Registries.MENU", Set.of("MenuType")),
    RECIPE_SERIALIZER("minecraft:recipe_serializer", "Registries.RECIPE_SERIALIZER", Set.of("RecipeSerializer")),
    ENCHANTMENT("minecraft:enchantment", "Registries.ENCHANTMENT", Set.of("Enchantment")),
    POTION("minecraft:potion", "Registries.POTION", Set.of("Potion")),
    // 键名以 1.20.1 客户端 jar 的字节为准：`class_7924`（Registries）里的字符串只有 `mob_effect`，
    // `status_effect` 在整个 jar 里一条都没有。此前写成 status_effect，于是快照器去解析一张不存在的注册表。
    STATUS_EFFECT("minecraft:mob_effect", "Registries.STATUS_EFFECT", Set.of("StatusEffect")),
    FLUID("minecraft:fluid", "Registries.FLUID", Set.of("Fluid")),
    ATTRIBUTE("minecraft:attribute", "Registries.ATTRIBUTE", Set.of("Attribute")),
    CREATIVE_MODE_TAB("minecraft:creative_mode_tab", "Registries.CREATIVE_MODE_TAB", Set.of("CreativeModeTab")),
    COMMAND_ARGUMENT_TYPE("minecraft:command_argument_type", "Registries.COMMAND_ARGUMENT_TYPE",
            Set.of("ArgumentTypeInfo")),
    /**
     * 判据触发器。**键还没被写真**：1.20.1 客户端 jar 里 `trigger_type` 一条都没有，
     * 连 `class_7924` 的注册表名清单里也没有这一项（54 个名字里没有它）。所以这个键目前是**未验证**的，
     * 快照器会在它身上逐条拒并点名原因——一个键未验证的槽位，不许拖垮另外十七个。
     */
    TRIGGER_TYPE("minecraft:trigger_type", "Registries.TRIGGER_TYPE", Set.of("CriterionTrigger"));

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
