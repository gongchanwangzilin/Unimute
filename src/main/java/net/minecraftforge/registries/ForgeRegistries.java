package net.minecraftforge.registries;

import dev.unimute.host.shims.ForgeRegistryHandle;
import net.minecraft.class_1291;
import net.minecraft.class_1299;
import net.minecraft.class_1320;
import net.minecraft.class_1535;
import net.minecraft.class_1792;
import net.minecraft.class_1842;
import net.minecraft.class_1865;
import net.minecraft.class_1887;
import net.minecraft.class_1959;
import net.minecraft.class_2248;
import net.minecraft.class_2314;
import net.minecraft.class_2378;
import net.minecraft.class_2396;
import net.minecraft.class_2591;
import net.minecraft.class_2806;
import net.minecraft.class_2939;
import net.minecraft.class_2941;
import net.minecraft.class_2960;
import net.minecraft.class_3031;
import net.minecraft.class_3414;
import net.minecraft.class_3448;
import net.minecraft.class_3611;
import net.minecraft.class_3852;
import net.minecraft.class_3917;
import net.minecraft.class_3956;
import net.minecraft.class_4140;
import net.minecraft.class_4149;
import net.minecraft.class_4158;
import net.minecraft.class_4168;
import net.minecraft.class_4170;
import net.minecraft.class_4648;
import net.minecraft.class_4652;
import net.minecraft.class_4663;
import net.minecraft.class_5321;
import net.minecraft.class_811;
import net.minecraftforge.fluids.FluidType;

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
 *
 * <p>上游的 {@code Keys} 内部类（{@code ResourceKey} 字段）一并提供（见文件末尾）：它的描述符里是
 * intermediary 名（{@code class_5321}/{@code class_2378}），与仓库其它垫片同一命名空间。
 */
public final class ForgeRegistries {

    public static final IForgeRegistry<Object> ITEMS = handle("minecraft:item");
    public static final IForgeRegistry<Object> BLOCKS = handle("minecraft:block");
    public static final IForgeRegistry<Object> ENTITY_TYPES = handle("minecraft:entity_type");
    public static final IForgeRegistry<Object> BLOCK_ENTITY_TYPES = handle("minecraft:block_entity_type");
    public static final IForgeRegistry<Object> FLUIDS = handle("minecraft:fluid");
    public static final IForgeRegistry<Object> MOB_EFFECTS = handle("minecraft:mob_effect");
    public static final IForgeRegistry<Object> SOUND_EVENTS = handle("minecraft:sound_event");
    /** 粒子类型注册表；{@link #PARTICLES} 与它是同一个实例的别名（上游两棵树各用了其中一个名字）。 */
    public static final IForgeRegistry<Object> PARTICLE_TYPES = handle("minecraft:particle_type");
    public static final IForgeRegistry<Object> PARTICLES = PARTICLE_TYPES;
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
    /** 命令参数类型注册表：上游字段类型的泛型实参是 {@code ArgumentTypeInfo<?,?>}（MC 类型，运行期是
     *  intermediary 名），擦除后就是 {@code IForgeRegistry}，与这里声明的描述符一致。 */
    public static final IForgeRegistry<Object> COMMAND_ARGUMENT_TYPES = handle("minecraft:command_argument_type");
    public static final IForgeRegistry<Object> BIOMES = handle("minecraft:worldgen/biome");

    /** 上游 {@code ForgeRegistries} 里有、此前本文件漏掉的十张原版注册表（按 {@code javap -p} 字段表补齐）。 */
    public static final IForgeRegistry<Object> PAINTING_VARIANTS = handle("minecraft:painting_variant");
    public static final IForgeRegistry<Object> WORLD_CARVERS = handle("minecraft:worldgen/carver");
    public static final IForgeRegistry<Object> CHUNK_STATUS = handle("minecraft:chunk_status");
    public static final IForgeRegistry<Object> BLOCK_STATE_PROVIDER_TYPES = handle("minecraft:worldgen/block_state_provider_type");
    public static final IForgeRegistry<Object> FOLIAGE_PLACER_TYPES = handle("minecraft:worldgen/foliage_placer_type");
    public static final IForgeRegistry<Object> TREE_DECORATOR_TYPES = handle("minecraft:worldgen/tree_decorator_type");
    public static final IForgeRegistry<Object> MEMORY_MODULE_TYPES = handle("minecraft:memory_module_type");
    public static final IForgeRegistry<Object> SENSOR_TYPES = handle("minecraft:sensor_type");
    public static final IForgeRegistry<Object> SCHEDULES = handle("minecraft:schedule");
    public static final IForgeRegistry<Object> ACTIVITIES = handle("minecraft:activity");

    /** 世界生成与战利品表一族（对面树逐表补的，按原版注册表键）。 */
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
    public static final IForgeRegistry<Object> STRUCTURES = handle("minecraft:worldgen/structure");

    /**
     * 上游还有四张<b>借 {@code DeferredRegister} 迟建</b>的注册表，这里<b>不声明</b>，因为它们不是加个字段就能对的：
     * {@code ENTITY_DATA_SERIALIZERS}、{@code GLOBAL_LOOT_MODIFIER_SERIALIZERS}、{@code BIOME_MODIFIER_SERIALIZERS}、
     * {@code STRUCTURE_MODIFIER_SERIALIZERS} 在上游是 {@code Supplier<IForgeRegistry<Codec<? extends X>>>}，
     * 由 {@code DEFERRED_*}（{@code DeferredRegister.create(ResourceKey, "forge")} 形态）在 {@code init()} 里建。
     * 我们的 {@code DeferredRegister} 目前只有 {@code create(IForgeRegistry, namespace)} 一种构造形态，
     * 所以这四张要连带「按 ResourceKey 建的 deferred 注册表」一起做——单独把字段声明成 {@code Supplier}
     * 而背后没有真注册表，就是把 codec 查询导到一个永远空的表上（模组的 {@code BiomeModifier} 全被判「未知类型」，
     * 世界生成静默丢失）。故按批做，不先出字段。
     */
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

    /**
     * 原版与 Forge 注册表的键（对标上游 {@code ForgeRegistries.Keys}）。
     *
     * <p>描述符里是 intermediary 名（{@code class_5321}/{@code class_2378}），与仓库其它垫片同一命名空间：
     * 模组字节在转换层被投影到同一套名字上，因此 {@code RegistryObject#getKey()} 与这里的键是同一类对象。
     *
     * <p><b>六个键没有提供</b>：{@code GLOBAL_LOOT_MODIFIER_SERIALIZERS}、{@code BIOME_MODIFIER_SERIALIZERS}、
     * {@code STRUCTURE_MODIFIER_SERIALIZERS}、{@code HOLDER_SET_TYPES}、{@code BIOME_MODIFIERS}、
     * {@code STRUCTURE_MODIFIERS}。它们的泛型实参是 {@code IGlobalLootModifier}、{@code BiomeModifier}、
     * {@code StructureModifier}、{@code HolderSetType}——这四个 Forge 类型本仓还没有。在这里少写一个字段会变成
     * {@code NoSuchFieldError}（明确），乱写一个占位类型则会编译过、运行期错位，所以选择前者并在此写明。
     */
    public static final class Keys {

        public static final class_5321<class_2378<class_2248>>  BLOCKS  = key("block");
        public static final class_5321<class_2378<class_3611>>  FLUIDS  = key("fluid");
        public static final class_5321<class_2378<class_1792>>   ITEMS   = key("item");
        public static final class_5321<class_2378<class_1291>> MOB_EFFECTS = key("mob_effect");
        public static final class_5321<class_2378<class_1842>> POTIONS = key("potion");
        public static final class_5321<class_2378<class_1320>> ATTRIBUTES = key("attribute");
        public static final class_5321<class_2378<class_3448<?>>> STAT_TYPES = key("stat_type");
        public static final class_5321<class_2378<class_2314<?, ?>>> COMMAND_ARGUMENT_TYPES = key("command_argument_type");
        public static final class_5321<class_2378<class_3414>> SOUND_EVENTS = key("sound_event");
        public static final class_5321<class_2378<class_1887>> ENCHANTMENTS = key("enchantment");
        public static final class_5321<class_2378<class_1299<?>>> ENTITY_TYPES = key("entity_type");
        public static final class_5321<class_2378<class_1535>> PAINTING_VARIANTS = key("painting_variant");
        public static final class_5321<class_2378<class_2396<?>>> PARTICLE_TYPES = key("particle_type");
        public static final class_5321<class_2378<class_3917<?>>> MENU_TYPES = key("menu");
        public static final class_5321<class_2378<class_2591<?>>> BLOCK_ENTITY_TYPES = key("block_entity_type");
        public static final class_5321<class_2378<class_3956<?>>> RECIPE_TYPES = key("recipe_type");
        public static final class_5321<class_2378<class_1865<?>>> RECIPE_SERIALIZERS = key("recipe_serializer");
        public static final class_5321<class_2378<class_3852>> VILLAGER_PROFESSIONS = key("villager_profession");
        public static final class_5321<class_2378<class_4158>> POI_TYPES = key("point_of_interest_type");
        public static final class_5321<class_2378<class_4140<?>>> MEMORY_MODULE_TYPES = key("memory_module_type");
        public static final class_5321<class_2378<class_4149<?>>> SENSOR_TYPES = key("sensor_type");
        public static final class_5321<class_2378<class_4170>> SCHEDULES = key("schedule");
        public static final class_5321<class_2378<class_4168>> ACTIVITIES = key("activity");
        public static final class_5321<class_2378<class_2939<?>>> WORLD_CARVERS = key("worldgen/carver");
        public static final class_5321<class_2378<class_3031<?>>> FEATURES = key("worldgen/feature");
        public static final class_5321<class_2378<class_2806>> CHUNK_STATUS = key("chunk_status");
        public static final class_5321<class_2378<class_4652<?>>> BLOCK_STATE_PROVIDER_TYPES = key("worldgen/block_state_provider_type");
        public static final class_5321<class_2378<class_4648<?>>> FOLIAGE_PLACER_TYPES = key("worldgen/foliage_placer_type");
        public static final class_5321<class_2378<class_4663<?>>> TREE_DECORATOR_TYPES = key("worldgen/tree_decorator_type");

        public static final class_5321<class_2378<class_1959>> BIOMES = key("worldgen/biome");

        public static final class_5321<class_2378<class_2941<?>>> ENTITY_DATA_SERIALIZERS = key("forge:entity_data_serializers");
        public static final class_5321<class_2378<FluidType>> FLUID_TYPES = key("forge:fluid_type");
        public static final class_5321<class_2378<class_811>> DISPLAY_CONTEXTS = key("forge:display_contexts");

        private static <T> class_5321<class_2378<T>> key(String name) {
            return class_5321.method_29180(new class_2960(name));
        }
    }
}
