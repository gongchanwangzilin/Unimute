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

    /*
     * 身份不变式的落地在别处，改这个文件的人必须知道（主导者 2026-12-01 裁定）：
     *
     * <p>「{@code ForgeRegistries.ITEMS} 与 {@code RegistryManager.ACTIVE.getRegistry("minecraft:item")}
     * 拿到的是同一个实例」这条不变式，**不由本类的 {@code <clinit>} 维护**——本类初始化时只造自报名字的句柄，
     * 不往任何全局表里塞东西。塞那一步在整合树的 {@code RegistryManager.ensureIssuedHandlesRegistered()}：
     * 它按 {@code ForgeRegistryHandle.issued()} 把已发出的句柄补进 {@code ACTIVE}，
     * 由 {@code getRegistry(...)} / {@code getRegistryNamesForSyncToClient()} / {@code getVanillaRegistryKeys()}
     * 三个入口在回答前调用。
     *
     * <p>为什么不在 {@code <clinit>} 里做：宿主/加载器「是否已就位」是时间性条件，
     * 而 {@code <clinit>} 一抛异常，这个 {@code Class} 就被标成 erroneous，
     * 之后每一次访问都是 {@code NoClassDefFoundError}——哪怕条件早已满足。一次早访问 = 整个 JVM 生命周期永久坏死。
     * 所以时序判据一律放使用点，本类只放常量与句柄。
     */
    private ForgeRegistries() {}

    private static IForgeRegistry<Object> handle(String registryName) {
        return ForgeRegistryHandle.of(registryName);
    }
}
