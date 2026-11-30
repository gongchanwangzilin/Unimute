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
 * {@code getRegistryName()} 认出「这是 {@code minecraft:item}」，于是延迟注册项能真的落进原版注册表。
 * 名字按原版 1.20.1 的注册表键写死在这里——那是原版数据，不是我们编的。
 *
 * <p><b>实现范围</b>：字段全部提供（覆盖 1.20.1 的主要注册表）；{@code IForgeRegistry#register(String,T)}
 * 转成同一条延迟落地路径；{@code getValue}/{@code getKey} 在宿主补上查询口之前抛（见实现类注释）。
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

    private static IForgeRegistry<Object> handle(String registryName) {
        return ForgeRegistryHandle.of(registryName);
    }
}
