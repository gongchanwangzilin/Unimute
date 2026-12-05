package net.minecraftforge.registries;

import dev.unimute.host.shims.ForgeRegistryHandle;
import net.minecraft.class_2960;
import net.minecraft.class_5321;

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
 * <p>{@code Keys} 内部类的 39 个字段全部声明（按上游 {@code javap -p} 逐条对过，名字一个不缺）。
 * 类型是本仓运行期的 {@code net.minecraft.class_5321<?>}（= {@code ResourceKey}）：这里写的是
 * intermediary 拼写，<b>不是</b> mojmap——我们运行期加载的游戏类就是 intermediary 名，写成
 * {@code net.minecraft.resources.ResourceKey} 会得到两个不同的类型身份。模组点 mojmap 名时由
 * {@code host/ModByteProjection} 投影到这里，名字齐 + 类型对齐，字段解析才成立。
 */
public final class ForgeRegistries {

    public static final IForgeRegistry<Object> ITEMS = handle("minecraft:item");
    public static final IForgeRegistry<Object> BLOCKS = handle("minecraft:block");
    public static final IForgeRegistry<Object> ENTITY_TYPES = handle("minecraft:entity_type");
    public static final IForgeRegistry<Object> BLOCK_ENTITY_TYPES = handle("minecraft:block_entity_type");
    public static final IForgeRegistry<Object> FLUIDS = handle("minecraft:fluid");
    public static final IForgeRegistry<Object> MOB_EFFECTS = handle("minecraft:mob_effect");
    public static final IForgeRegistry<Object> SOUND_EVENTS = handle("minecraft:sound_event");
    public static final IForgeRegistry<Object> PARTICLE_TYPES = handle("minecraft:particle_type");
    public static final IForgeRegistry<Object> ENCHANTMENTS = handle("minecraft:enchantment");
    public static final IForgeRegistry<Object> POTIONS = handle("minecraft:potion");
    public static final IForgeRegistry<Object> RECIPE_SERIALIZERS = handle("minecraft:recipe_serializer");
    public static final IForgeRegistry<Object> RECIPE_TYPES = handle("minecraft:recipe_type");
    public static final IForgeRegistry<Object> ATTRIBUTES = handle("minecraft:attribute");
    public static final IForgeRegistry<Object> MENU_TYPES = handle("minecraft:menu");
    public static final IForgeRegistry<Object> STAT_TYPES = handle("minecraft:stat_type");
    public static final IForgeRegistry<Object> POI_TYPES = handle("minecraft:point_of_interest_type");
    public static final IForgeRegistry<Object> VILLAGER_PROFESSIONS = handle("minecraft:villager_profession");
    public static final IForgeRegistry<Object> FEATURES = handle("minecraft:worldgen/feature");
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

    /**
     * 上游 {@code ForgeRegistries.Keys}：每张注册表<b>自身</b>的 {@code ResourceKey}。
     *
     * <p>模组字节码用 {@code GETSTATIC ForgeRegistries$Keys.BLOCKS} 取它，描述符是
     * {@code Lnet/minecraft/resources/ResourceKey;}（未重映射）／{@code Lnet/minecraft/class_5321;}（重映射后），
     * 所以这里字段的类型必须是运行期真实的那一个类：{@code class_5321}。
     *
     * <h2>值是真键，不是自己拼的字符串</h2>
     *
     * <p>每个值都由原版自己的 {@code ResourceKey#createRegistryKey}（intermediary {@code method_29180}）
     * 产出——它内部按路径缓存同一实例，所以 {@code Keys.BLOCKS} 与 {@code Registry#getKey()}
     * （intermediary {@code method_30517}）拿到的是<b>同一个</b>对象，模组拿它当 Map 键、做身份比较都成立。
     * 名字与路径逐个取自上游 47.4.28 的 {@code <clinit>}（39 个字段，含 {@code forge:} 前缀的那几个）。
     *
     * <h2>为什么不是 null 也不是空实现</h2>
     *
     * <p>返回 {@code null} 会让 {@code Registry#get(ResourceKey)} 一类调用抛 NPE 或静默取不到东西；
     * 自己 {@code new} 一个同名 {@code ResourceKey} 则会在身份比较上失败（模组惯用 {@code ==} 比注册表键）。
     * 这两条都比「缺字段」更难查，所以宁可缺字段——但现在不缺了。
     */
    public static final class Keys {

        public static final class_5321<?> BLOCKS = key("block");
        public static final class_5321<?> FLUIDS = key("fluid");
        public static final class_5321<?> ITEMS = key("item");
        public static final class_5321<?> MOB_EFFECTS = key("mob_effect");
        public static final class_5321<?> POTIONS = key("potion");
        public static final class_5321<?> ATTRIBUTES = key("attribute");
        public static final class_5321<?> STAT_TYPES = key("stat_type");
        public static final class_5321<?> COMMAND_ARGUMENT_TYPES = key("command_argument_type");
        public static final class_5321<?> SOUND_EVENTS = key("sound_event");
        public static final class_5321<?> ENCHANTMENTS = key("enchantment");
        public static final class_5321<?> ENTITY_TYPES = key("entity_type");
        public static final class_5321<?> PAINTING_VARIANTS = key("painting_variant");
        public static final class_5321<?> PARTICLE_TYPES = key("particle_type");
        public static final class_5321<?> MENU_TYPES = key("menu");
        public static final class_5321<?> BLOCK_ENTITY_TYPES = key("block_entity_type");
        public static final class_5321<?> RECIPE_TYPES = key("recipe_type");
        public static final class_5321<?> RECIPE_SERIALIZERS = key("recipe_serializer");
        public static final class_5321<?> VILLAGER_PROFESSIONS = key("villager_profession");
        public static final class_5321<?> POI_TYPES = key("point_of_interest_type");
        public static final class_5321<?> MEMORY_MODULE_TYPES = key("memory_module_type");
        public static final class_5321<?> SENSOR_TYPES = key("sensor_type");
        public static final class_5321<?> SCHEDULES = key("schedule");
        public static final class_5321<?> ACTIVITIES = key("activity");
        public static final class_5321<?> WORLD_CARVERS = key("worldgen/carver");
        public static final class_5321<?> FEATURES = key("worldgen/feature");
        public static final class_5321<?> CHUNK_STATUS = key("chunk_status");
        public static final class_5321<?> BLOCK_STATE_PROVIDER_TYPES = key("worldgen/block_state_provider_type");
        public static final class_5321<?> FOLIAGE_PLACER_TYPES = key("worldgen/foliage_placer_type");
        public static final class_5321<?> TREE_DECORATOR_TYPES = key("worldgen/tree_decorator_type");
        public static final class_5321<?> BIOMES = key("worldgen/biome");
        public static final class_5321<?> ENTITY_DATA_SERIALIZERS = key("forge", "entity_data_serializers");
        public static final class_5321<?> GLOBAL_LOOT_MODIFIER_SERIALIZERS =
                key("forge", "global_loot_modifier_serializers");
        public static final class_5321<?> BIOME_MODIFIER_SERIALIZERS = key("forge", "biome_modifier_serializers");
        public static final class_5321<?> STRUCTURE_MODIFIER_SERIALIZERS =
                key("forge", "structure_modifier_serializers");
        public static final class_5321<?> FLUID_TYPES = key("forge", "fluid_type");
        public static final class_5321<?> HOLDER_SET_TYPES = key("forge", "holder_set_type");
        public static final class_5321<?> DISPLAY_CONTEXTS = key("forge", "display_contexts");
        public static final class_5321<?> BIOME_MODIFIERS = key("forge", "biome_modifier");
        public static final class_5321<?> STRUCTURE_MODIFIERS = key("forge", "structure_modifier");

        private Keys() {}

        /** 原版 {@code ResourceKey#createRegistryKey(ResourceLocation)}：单参数名走 {@code minecraft:} 命名空间。 */
        private static class_5321<?> key(String path) {
            return class_5321.method_29180(new class_2960("minecraft", path));
        }

        /** 带命名空间的那种（上游 {@code forge:*} 那几行）。 */
        private static class_5321<?> key(String namespace, String path) {
            return class_5321.method_29180(new class_2960(namespace, path));
        }
    }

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
