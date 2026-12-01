package net.minecraftforge.registries;

import dev.unimute.host.shims.ForgeRegistryHandle;

/**
 * 原版注册表的入口（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.registries.ForgeRegistries}）。
 *
 * <p>模组加载期最常写的两行都在这里：{@code DeferredRegister.create(ForgeRegistries.ITEMS, MODID)} 与
 * {@code ForgeRegistries.BLOCKS.getValue(id)}。**字段**（不是方法）是上游的形状，模组字节码用
 * {@code GETSTATIC} 取，所以这里必须是 {@code public static final} 字段。
 *
 * <p>每个字段都是一张<b>自报名字</b>的表句柄（{@link ForgeRegistryHandle}）：宿主的落地台账按
 * {@code registryKeyName()} 认出「这是 {@code minecraft:item}」，于是延迟注册项能真的落进原版注册表
 * （名字查询走宿主侧方法；模组面看到的 {@code getRegistryName()} 仍按上游返回 {@code ResourceLocation}）。
 * 名字按原版 1.20.1 的注册表键写死在这里——那是原版数据，不是我们编的。
 *
 * <p><b>实现范围</b>：字段全部提供（覆盖 1.20.1 的主要注册表）；{@code IForgeRegistry#register(String,T)}
 * 转成同一条延迟落地路径；{@code getValue}/{@code getKey}/{@code containsKey}/{@code getKeys}/
 * {@code getValues}/{@code getEntries} 读这一次运行的原版注册表（真值）。
 * 上游的 {@code Keys} 内部类（{@code ResourceKey} 字段）<b>不在这里声明</b>：它的描述符里是 mojmap 的
 * {@code net.minecraft.resources.ResourceKey}，我们运行期是 intermediary 名，等映射投影落地后再补。
 */
public final class ForgeRegistries {

    public static final IForgeRegistry<Object> ITEMS = handle("minecraft:item");
    public static final IForgeRegistry<Object> BLOCKS = handle("minecraft:block");
    public static final IForgeRegistry<Object> ENTITY_TYPES = handle("minecraft:entity_type");
    public static final IForgeRegistry<Object> BLOCK_ENTITY_TYPES = handle("minecraft:block_entity_type");
    public static final IForgeRegistry<Object> FLUIDS = handle("minecraft:fluid");
    public static final IForgeRegistry<Object> MOB_EFFECTS = handle("minecraft:mob_effect");
    public static final IForgeRegistry<Object> SOUND_EVENTS = handle("minecraft:sound_event");
    public static final IForgeRegistry<Object> PARTICLES = handle("minecraft:particle_type");
    public static final IForgeRegistry<Object> PARTICLE_TYPES = PARTICLES;
    public static final IForgeRegistry<Object> ENCHANTMENTS = handle("minecraft:enchantment");
    public static final IForgeRegistry<Object> POTIONS = handle("minecraft:potion");
    public static final IForgeRegistry<Object> RECIPE_SERIALIZERS = handle("minecraft:recipe_serializer");
    public static final IForgeRegistry<Object> RECIPE_TYPES = handle("minecraft:recipe_type");
    public static final IForgeRegistry<Object> ATTRIBUTES = handle("minecraft:attribute");
    public static final IForgeRegistry<Object> MENU_TYPES = handle("minecraft:menu");
    public static final IForgeRegistry<Object> STAT_TYPES = handle("minecraft:stat_type");
    public static final IForgeRegistry<Object> POI_TYPES = handle("minecraft:point_of_interest_type");
    public static final IForgeRegistry<Object> VILLAGER_PROFESSIONS = handle("minecraft:villager_profession");
    public static final IForgeRegistry<Object> FEATURES = handle("minecraft:feature");
    public static final IForgeRegistry<Object> STRUCTURE_TYPES = handle("minecraft:worldgen/structure_type");
    public static final IForgeRegistry<Object> STRUCTURE_PIECE_TYPES = handle("minecraft:worldgen/structure_piece");
    public static final IForgeRegistry<Object> PLACEMENT_MODIFIER_TYPES = handle("minecraft:worldgen/placement_modifier_type");
    public static final IForgeRegistry<Object> BIOME_SOURCE_TYPES = handle("minecraft:worldgen/biome_source");
    public static final IForgeRegistry<Object> CHUNK_GENERATOR_TYPES = handle("minecraft:worldgen/chunk_generator");
    public static final IForgeRegistry<Object> BLOCK_PREDICATE_TYPES = handle("minecraft:worldgen/block_predicate_type");
    public static final IForgeRegistry<Object> CARVERS = handle("minecraft:carver");
    public static final IForgeRegistry<Object> DATA_SERIALIZERS = handle("minecraft:data_serializer_type");
    public static final IForgeRegistry<Object> LOOT_ITEM_FUNCTIONS = handle("minecraft:loot_function");
    public static final IForgeRegistry<Object> LOOT_NUMBER_PROVIDER_TYPES = handle("minecraft:loot_number_provider_type");
    public static final IForgeRegistry<Object> LOOT_NBT_PROVIDER_TYPES = handle("minecraft:loot_nbt_provider_type");
    public static final IForgeRegistry<Object> LOOT_POOL_ENTRY_TYPES = handle("minecraft:loot_pool_entry_type");
    public static final IForgeRegistry<Object> LOOT_CONDITION_TYPES = handle("minecraft:loot_condition_type");
    public static final IForgeRegistry<Object> LOOT_SCORE_PROVIDER_TYPES = handle("minecraft:loot_score_provider_type");
    /** 命令参数类型注册表：上游字段类型的泛型实参是 {@code ArgumentTypeInfo<?,?>}（MC 类型，运行期是
     *  intermediary 名），擦除后就是 {@code IForgeRegistry}，与这里声明的描述符一致。 */
    public static final IForgeRegistry<Object> COMMAND_ARGUMENT_TYPES = handle("minecraft:command_argument_type");
    public static final IForgeRegistry<Object> BIOMES = handle("minecraft:worldgen/biome");
    public static final IForgeRegistry<Object> STRUCTURES = handle("minecraft:worldgen/structure");

    private ForgeRegistries() {}

    /**
     * 建一张表。{@code ForgeRegistryHandle.of} 保证同名同实例，所以身份比较与当 Map 键都成立。
     *
     * <p><b>这里不登记进 {@code RegistryManager}</b>。把句柄写进注册表是「时间性前置条件」，
     * 放在 {@code <clinit>} 里就天然不合法：字段初始化一旦抛出，JVM 会把整个类标成
     * {@code Class erroneous}，此后每一次访问（哪怕只是读一个没被用到的字段）都变成
     * {@code NoClassDefFoundError}，且这一状态贯穿整条 JVM 生命周期、不可恢复。
     * 「谁建的表谁进 ACTIVE」这条不变式落在 {@code RegistryManager.ensureIssuedHandlesRegistered()}，
     * 由它在使用点（注册路径真正取表时）校对并补齐，不在类初始化期替它做。
     *
     * <p>注：改成这个方法不写 {@code ACTIVE} 之后，三路合并会把整合侧「建表即写 ACTIVE」
     * 那一行原样并回来——本文件相对含该行的版本是「删除了它」，合并时保留本侧即可；
     * 若合并后又出现 {@code putRegistry} 调用，按本条注释处理，不要留着。
     */
    private static IForgeRegistry<Object> handle(String registryName) {
        return ForgeRegistryHandle.of(registryName);
    }
}
