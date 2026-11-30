package net.minecraftforge.common;

import net.minecraft.class_1299;
import net.minecraft.class_1792;
import net.minecraft.class_1959;
import net.minecraft.class_2248;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_3611;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraft.class_7924;

/**
 * Forge 自带的标签常量（对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.Tags}，
 * 上游源码 {@code MCForge-1.20.1/src/main/java/net/minecraftforge/common/Tags.java}，共 336 条，逐条照抄）。
 *
 * <p><b>为什么这些常量必须是真值</b>：它们在模组的 {@code <clinit>} 里被读进字段、被 {@code ==} 比较、
 * 被当作集合的键。给 {@code null} 会让模组类初始化当场 NPE；每次 {@code new} 一个新实例会让
 * {@code ==} 判据永远为假——两种都会表现成「这个模组默默不生效」，而玩家只会说模组坏了。
 * 所以这里每一个常量都是 {@code TagKey.create(注册表键, forge:名字)} 构造出来的**真实例**，
 * 注册表键直接取原版 {@code class_7924} 的静态字段（同一个对象，不是复制品）。
 *
 * <p><b>十六个 {@code DYES_*} 的取值来源</b>：上游写的是 {@code DyeColor.X.getTag()}，而那个方法是 Forge 给
 * 原版类打的补丁，我们的客户端 jar 里没有它。按 Forge 随包发布的数据文件核对（
 * {@code forge-1.20.1-47.4.28-universal.jar} 里 {@code data/forge/tags/items/dyes/{black,light_blue,…}.json}
 * 共 16 份），它算出来的就是 {@code forge:dyes/<颜色小写>}，所以这里直接按那个名字构造——同一份语义，
 * 不依赖一个我们并不提供的补丁方法。
 *
 * <p><b>与上游的差别</b>：上游把常量写在 {@code init()} 之后的静态初始化里，由 {@code Tags.init()} 驱动；
 * 我们的常量是普通静态终态字段，读取时才初始化，因此 {@link #init()} 是空操作——保留它是因为上游的
 * {@code init()} 在公开面上，删掉会让调用它的模组在链接期拿不到方法。
 *
 * <p><b>命名空间</b>：本仓库运行期与编译期统一用 intermediary 命名（见 {@code build.gradle}），
 * 所以 {@code Block}/{@code Item}/{@code Fluid}/{@code EntityType}/{@code Biome} 写的是
 * {@code class_2248}/{@code class_1792}/{@code class_3611}/{@code class_1299}/{@code class_1959}。
 */
public final class Tags
{
    /** 上游同名方法：我们所有常量在 {@code <clinit>} 里就是真的，没有需要「再初始化」的一步。 */
    public static void init()
    {
    }

    private Tags() {}

    /**
     * 建一个 {@code forge:} 命名空间的标签键。
     *
     * <p>注册表键是形参：上游每个内部类各写一遍 {@code TagKey.create(Registries.X, …)}，
     * 我们把「注册表键 → 标签键」这一跳收成一处，五个内部类共用同一份构造逻辑。
     */
    private static <T> class_6862<T> tag(class_5321<? extends class_2378<T>> registry, String name)
    {
        return class_6862.method_40092(registry, new class_2960("forge", name));
    }

    /** 方块标签（{@code minecraft:block} 注册表）。 上游 106 条。 */
    public static final class Blocks
    {
        public static final class_6862<class_2248> BARRELS = tag(class_7924.field_41254, "barrels");
        public static final class_6862<class_2248> BARRELS_WOODEN = tag(class_7924.field_41254, "barrels/wooden");
        public static final class_6862<class_2248> BOOKSHELVES = tag(class_7924.field_41254, "bookshelves");
        public static final class_6862<class_2248> CHESTS = tag(class_7924.field_41254, "chests");
        public static final class_6862<class_2248> CHESTS_ENDER = tag(class_7924.field_41254, "chests/ender");
        public static final class_6862<class_2248> CHESTS_TRAPPED = tag(class_7924.field_41254, "chests/trapped");
        public static final class_6862<class_2248> CHESTS_WOODEN = tag(class_7924.field_41254, "chests/wooden");
        public static final class_6862<class_2248> CHORUS_ADDITIONALLY_GROWS_ON = tag(class_7924.field_41254, "chorus_additionally_grows_on");
        public static final class_6862<class_2248> COBBLESTONE = tag(class_7924.field_41254, "cobblestone");
        public static final class_6862<class_2248> COBBLESTONE_NORMAL = tag(class_7924.field_41254, "cobblestone/normal");
        public static final class_6862<class_2248> COBBLESTONE_INFESTED = tag(class_7924.field_41254, "cobblestone/infested");
        public static final class_6862<class_2248> COBBLESTONE_MOSSY = tag(class_7924.field_41254, "cobblestone/mossy");
        public static final class_6862<class_2248> COBBLESTONE_DEEPSLATE = tag(class_7924.field_41254, "cobblestone/deepslate");
        public static final class_6862<class_2248> END_STONES = tag(class_7924.field_41254, "end_stones");
        public static final class_6862<class_2248> ENDERMAN_PLACE_ON_BLACKLIST = tag(class_7924.field_41254, "enderman_place_on_blacklist");
        public static final class_6862<class_2248> FENCE_GATES = tag(class_7924.field_41254, "fence_gates");
        public static final class_6862<class_2248> FENCE_GATES_WOODEN = tag(class_7924.field_41254, "fence_gates/wooden");
        public static final class_6862<class_2248> FENCES = tag(class_7924.field_41254, "fences");
        public static final class_6862<class_2248> FENCES_NETHER_BRICK = tag(class_7924.field_41254, "fences/nether_brick");
        public static final class_6862<class_2248> FENCES_WOODEN = tag(class_7924.field_41254, "fences/wooden");
        public static final class_6862<class_2248> GLASS = tag(class_7924.field_41254, "glass");
        public static final class_6862<class_2248> GLASS_BLACK = tag(class_7924.field_41254, "glass/black");
        public static final class_6862<class_2248> GLASS_BLUE = tag(class_7924.field_41254, "glass/blue");
        public static final class_6862<class_2248> GLASS_BROWN = tag(class_7924.field_41254, "glass/brown");
        public static final class_6862<class_2248> GLASS_COLORLESS = tag(class_7924.field_41254, "glass/colorless");
        public static final class_6862<class_2248> GLASS_CYAN = tag(class_7924.field_41254, "glass/cyan");
        public static final class_6862<class_2248> GLASS_GRAY = tag(class_7924.field_41254, "glass/gray");
        public static final class_6862<class_2248> GLASS_GREEN = tag(class_7924.field_41254, "glass/green");
        public static final class_6862<class_2248> GLASS_LIGHT_BLUE = tag(class_7924.field_41254, "glass/light_blue");
        public static final class_6862<class_2248> GLASS_LIGHT_GRAY = tag(class_7924.field_41254, "glass/light_gray");
        public static final class_6862<class_2248> GLASS_LIME = tag(class_7924.field_41254, "glass/lime");
        public static final class_6862<class_2248> GLASS_MAGENTA = tag(class_7924.field_41254, "glass/magenta");
        public static final class_6862<class_2248> GLASS_ORANGE = tag(class_7924.field_41254, "glass/orange");
        public static final class_6862<class_2248> GLASS_PINK = tag(class_7924.field_41254, "glass/pink");
        public static final class_6862<class_2248> GLASS_PURPLE = tag(class_7924.field_41254, "glass/purple");
        public static final class_6862<class_2248> GLASS_RED = tag(class_7924.field_41254, "glass/red");
        public static final class_6862<class_2248> GLASS_SILICA = tag(class_7924.field_41254, "glass/silica");
        public static final class_6862<class_2248> GLASS_TINTED = tag(class_7924.field_41254, "glass/tinted");
        public static final class_6862<class_2248> GLASS_WHITE = tag(class_7924.field_41254, "glass/white");
        public static final class_6862<class_2248> GLASS_YELLOW = tag(class_7924.field_41254, "glass/yellow");
        public static final class_6862<class_2248> GLASS_PANES = tag(class_7924.field_41254, "glass_panes");
        public static final class_6862<class_2248> GLASS_PANES_BLACK = tag(class_7924.field_41254, "glass_panes/black");
        public static final class_6862<class_2248> GLASS_PANES_BLUE = tag(class_7924.field_41254, "glass_panes/blue");
        public static final class_6862<class_2248> GLASS_PANES_BROWN = tag(class_7924.field_41254, "glass_panes/brown");
        public static final class_6862<class_2248> GLASS_PANES_COLORLESS = tag(class_7924.field_41254, "glass_panes/colorless");
        public static final class_6862<class_2248> GLASS_PANES_CYAN = tag(class_7924.field_41254, "glass_panes/cyan");
        public static final class_6862<class_2248> GLASS_PANES_GRAY = tag(class_7924.field_41254, "glass_panes/gray");
        public static final class_6862<class_2248> GLASS_PANES_GREEN = tag(class_7924.field_41254, "glass_panes/green");
        public static final class_6862<class_2248> GLASS_PANES_LIGHT_BLUE = tag(class_7924.field_41254, "glass_panes/light_blue");
        public static final class_6862<class_2248> GLASS_PANES_LIGHT_GRAY = tag(class_7924.field_41254, "glass_panes/light_gray");
        public static final class_6862<class_2248> GLASS_PANES_LIME = tag(class_7924.field_41254, "glass_panes/lime");
        public static final class_6862<class_2248> GLASS_PANES_MAGENTA = tag(class_7924.field_41254, "glass_panes/magenta");
        public static final class_6862<class_2248> GLASS_PANES_ORANGE = tag(class_7924.field_41254, "glass_panes/orange");
        public static final class_6862<class_2248> GLASS_PANES_PINK = tag(class_7924.field_41254, "glass_panes/pink");
        public static final class_6862<class_2248> GLASS_PANES_PURPLE = tag(class_7924.field_41254, "glass_panes/purple");
        public static final class_6862<class_2248> GLASS_PANES_RED = tag(class_7924.field_41254, "glass_panes/red");
        public static final class_6862<class_2248> GLASS_PANES_WHITE = tag(class_7924.field_41254, "glass_panes/white");
        public static final class_6862<class_2248> GLASS_PANES_YELLOW = tag(class_7924.field_41254, "glass_panes/yellow");
        public static final class_6862<class_2248> GRAVEL = tag(class_7924.field_41254, "gravel");
        public static final class_6862<class_2248> NETHERRACK = tag(class_7924.field_41254, "netherrack");
        public static final class_6862<class_2248> OBSIDIAN = tag(class_7924.field_41254, "obsidian");
        public static final class_6862<class_2248> ORE_BEARING_GROUND_DEEPSLATE = tag(class_7924.field_41254, "ore_bearing_ground/deepslate");
        public static final class_6862<class_2248> ORE_BEARING_GROUND_NETHERRACK = tag(class_7924.field_41254, "ore_bearing_ground/netherrack");
        public static final class_6862<class_2248> ORE_BEARING_GROUND_STONE = tag(class_7924.field_41254, "ore_bearing_ground/stone");
        public static final class_6862<class_2248> ORE_RATES_DENSE = tag(class_7924.field_41254, "ore_rates/dense");
        public static final class_6862<class_2248> ORE_RATES_SINGULAR = tag(class_7924.field_41254, "ore_rates/singular");
        public static final class_6862<class_2248> ORE_RATES_SPARSE = tag(class_7924.field_41254, "ore_rates/sparse");
        public static final class_6862<class_2248> ORES = tag(class_7924.field_41254, "ores");
        public static final class_6862<class_2248> ORES_COAL = tag(class_7924.field_41254, "ores/coal");
        public static final class_6862<class_2248> ORES_COPPER = tag(class_7924.field_41254, "ores/copper");
        public static final class_6862<class_2248> ORES_DIAMOND = tag(class_7924.field_41254, "ores/diamond");
        public static final class_6862<class_2248> ORES_EMERALD = tag(class_7924.field_41254, "ores/emerald");
        public static final class_6862<class_2248> ORES_GOLD = tag(class_7924.field_41254, "ores/gold");
        public static final class_6862<class_2248> ORES_IRON = tag(class_7924.field_41254, "ores/iron");
        public static final class_6862<class_2248> ORES_LAPIS = tag(class_7924.field_41254, "ores/lapis");
        public static final class_6862<class_2248> ORES_NETHERITE_SCRAP = tag(class_7924.field_41254, "ores/netherite_scrap");
        public static final class_6862<class_2248> ORES_QUARTZ = tag(class_7924.field_41254, "ores/quartz");
        public static final class_6862<class_2248> ORES_REDSTONE = tag(class_7924.field_41254, "ores/redstone");
        public static final class_6862<class_2248> ORES_IN_GROUND_DEEPSLATE = tag(class_7924.field_41254, "ores_in_ground/deepslate");
        public static final class_6862<class_2248> ORES_IN_GROUND_NETHERRACK = tag(class_7924.field_41254, "ores_in_ground/netherrack");
        public static final class_6862<class_2248> ORES_IN_GROUND_STONE = tag(class_7924.field_41254, "ores_in_ground/stone");
        public static final class_6862<class_2248> SAND = tag(class_7924.field_41254, "sand");
        public static final class_6862<class_2248> SAND_COLORLESS = tag(class_7924.field_41254, "sand/colorless");
        public static final class_6862<class_2248> SAND_RED = tag(class_7924.field_41254, "sand/red");
        public static final class_6862<class_2248> SANDSTONE = tag(class_7924.field_41254, "sandstone");
        public static final class_6862<class_2248> STAINED_GLASS = tag(class_7924.field_41254, "stained_glass");
        public static final class_6862<class_2248> STAINED_GLASS_PANES = tag(class_7924.field_41254, "stained_glass_panes");
        public static final class_6862<class_2248> STONE = tag(class_7924.field_41254, "stone");
        public static final class_6862<class_2248> STORAGE_BLOCKS = tag(class_7924.field_41254, "storage_blocks");
        public static final class_6862<class_2248> STORAGE_BLOCKS_AMETHYST = tag(class_7924.field_41254, "storage_blocks/amethyst");
        public static final class_6862<class_2248> STORAGE_BLOCKS_COAL = tag(class_7924.field_41254, "storage_blocks/coal");
        public static final class_6862<class_2248> STORAGE_BLOCKS_COPPER = tag(class_7924.field_41254, "storage_blocks/copper");
        public static final class_6862<class_2248> STORAGE_BLOCKS_DIAMOND = tag(class_7924.field_41254, "storage_blocks/diamond");
        public static final class_6862<class_2248> STORAGE_BLOCKS_EMERALD = tag(class_7924.field_41254, "storage_blocks/emerald");
        public static final class_6862<class_2248> STORAGE_BLOCKS_GOLD = tag(class_7924.field_41254, "storage_blocks/gold");
        public static final class_6862<class_2248> STORAGE_BLOCKS_IRON = tag(class_7924.field_41254, "storage_blocks/iron");
        public static final class_6862<class_2248> STORAGE_BLOCKS_LAPIS = tag(class_7924.field_41254, "storage_blocks/lapis");
        public static final class_6862<class_2248> STORAGE_BLOCKS_NETHERITE = tag(class_7924.field_41254, "storage_blocks/netherite");
        public static final class_6862<class_2248> STORAGE_BLOCKS_QUARTZ = tag(class_7924.field_41254, "storage_blocks/quartz");
        public static final class_6862<class_2248> STORAGE_BLOCKS_RAW_COPPER = tag(class_7924.field_41254, "storage_blocks/raw_copper");
        public static final class_6862<class_2248> STORAGE_BLOCKS_RAW_GOLD = tag(class_7924.field_41254, "storage_blocks/raw_gold");
        public static final class_6862<class_2248> STORAGE_BLOCKS_RAW_IRON = tag(class_7924.field_41254, "storage_blocks/raw_iron");
        public static final class_6862<class_2248> STORAGE_BLOCKS_REDSTONE = tag(class_7924.field_41254, "storage_blocks/redstone");
        public static final class_6862<class_2248> NEEDS_WOOD_TOOL = tag(class_7924.field_41254, "needs_wood_tool");
        public static final class_6862<class_2248> NEEDS_GOLD_TOOL = tag(class_7924.field_41254, "needs_gold_tool");
        public static final class_6862<class_2248> NEEDS_NETHERITE_TOOL = tag(class_7924.field_41254, "needs_netherite_tool");

        private Blocks() {}
    }

    /** 实体类型标签（{@code minecraft:entity_type} 注册表）。 上游 1 条。 */
    public static final class EntityTypes
    {
        public static final class_6862<class_1299<?>> BOSSES = tag(class_7924.field_41266, "bosses");

        private EntityTypes() {}
    }

    /** 物品标签（{@code minecraft:item} 注册表）。 上游 181 条。 */
    public static final class Items
    {
        public static final class_6862<class_1792> BARRELS = tag(class_7924.field_41197, "barrels");
        public static final class_6862<class_1792> BARRELS_WOODEN = tag(class_7924.field_41197, "barrels/wooden");
        public static final class_6862<class_1792> BONES = tag(class_7924.field_41197, "bones");
        public static final class_6862<class_1792> BOOKSHELVES = tag(class_7924.field_41197, "bookshelves");
        public static final class_6862<class_1792> CHESTS = tag(class_7924.field_41197, "chests");
        public static final class_6862<class_1792> CHESTS_ENDER = tag(class_7924.field_41197, "chests/ender");
        public static final class_6862<class_1792> CHESTS_TRAPPED = tag(class_7924.field_41197, "chests/trapped");
        public static final class_6862<class_1792> CHESTS_WOODEN = tag(class_7924.field_41197, "chests/wooden");
        public static final class_6862<class_1792> COBBLESTONE = tag(class_7924.field_41197, "cobblestone");
        public static final class_6862<class_1792> COBBLESTONE_NORMAL = tag(class_7924.field_41197, "cobblestone/normal");
        public static final class_6862<class_1792> COBBLESTONE_INFESTED = tag(class_7924.field_41197, "cobblestone/infested");
        public static final class_6862<class_1792> COBBLESTONE_MOSSY = tag(class_7924.field_41197, "cobblestone/mossy");
        public static final class_6862<class_1792> COBBLESTONE_DEEPSLATE = tag(class_7924.field_41197, "cobblestone/deepslate");
        public static final class_6862<class_1792> CROPS = tag(class_7924.field_41197, "crops");
        public static final class_6862<class_1792> CROPS_BEETROOT = tag(class_7924.field_41197, "crops/beetroot");
        public static final class_6862<class_1792> CROPS_CARROT = tag(class_7924.field_41197, "crops/carrot");
        public static final class_6862<class_1792> CROPS_NETHER_WART = tag(class_7924.field_41197, "crops/nether_wart");
        public static final class_6862<class_1792> CROPS_POTATO = tag(class_7924.field_41197, "crops/potato");
        public static final class_6862<class_1792> CROPS_WHEAT = tag(class_7924.field_41197, "crops/wheat");
        public static final class_6862<class_1792> DUSTS = tag(class_7924.field_41197, "dusts");
        public static final class_6862<class_1792> DUSTS_PRISMARINE = tag(class_7924.field_41197, "dusts/prismarine");
        public static final class_6862<class_1792> DUSTS_REDSTONE = tag(class_7924.field_41197, "dusts/redstone");
        public static final class_6862<class_1792> DUSTS_GLOWSTONE = tag(class_7924.field_41197, "dusts/glowstone");
        public static final class_6862<class_1792> DYES = tag(class_7924.field_41197, "dyes");
        public static final class_6862<class_1792> DYES_BLACK = tag(class_7924.field_41197, "dyes/black");
        public static final class_6862<class_1792> DYES_RED = tag(class_7924.field_41197, "dyes/red");
        public static final class_6862<class_1792> DYES_GREEN = tag(class_7924.field_41197, "dyes/green");
        public static final class_6862<class_1792> DYES_BROWN = tag(class_7924.field_41197, "dyes/brown");
        public static final class_6862<class_1792> DYES_BLUE = tag(class_7924.field_41197, "dyes/blue");
        public static final class_6862<class_1792> DYES_PURPLE = tag(class_7924.field_41197, "dyes/purple");
        public static final class_6862<class_1792> DYES_CYAN = tag(class_7924.field_41197, "dyes/cyan");
        public static final class_6862<class_1792> DYES_LIGHT_GRAY = tag(class_7924.field_41197, "dyes/light_gray");
        public static final class_6862<class_1792> DYES_GRAY = tag(class_7924.field_41197, "dyes/gray");
        public static final class_6862<class_1792> DYES_PINK = tag(class_7924.field_41197, "dyes/pink");
        public static final class_6862<class_1792> DYES_LIME = tag(class_7924.field_41197, "dyes/lime");
        public static final class_6862<class_1792> DYES_YELLOW = tag(class_7924.field_41197, "dyes/yellow");
        public static final class_6862<class_1792> DYES_LIGHT_BLUE = tag(class_7924.field_41197, "dyes/light_blue");
        public static final class_6862<class_1792> DYES_MAGENTA = tag(class_7924.field_41197, "dyes/magenta");
        public static final class_6862<class_1792> DYES_ORANGE = tag(class_7924.field_41197, "dyes/orange");
        public static final class_6862<class_1792> DYES_WHITE = tag(class_7924.field_41197, "dyes/white");
        public static final class_6862<class_1792> EGGS = tag(class_7924.field_41197, "eggs");
        public static final class_6862<class_1792> ENCHANTING_FUELS = tag(class_7924.field_41197, "enchanting_fuels");
        public static final class_6862<class_1792> END_STONES = tag(class_7924.field_41197, "end_stones");
        public static final class_6862<class_1792> ENDER_PEARLS = tag(class_7924.field_41197, "ender_pearls");
        public static final class_6862<class_1792> FEATHERS = tag(class_7924.field_41197, "feathers");
        public static final class_6862<class_1792> FENCE_GATES = tag(class_7924.field_41197, "fence_gates");
        public static final class_6862<class_1792> FENCE_GATES_WOODEN = tag(class_7924.field_41197, "fence_gates/wooden");
        public static final class_6862<class_1792> FENCES = tag(class_7924.field_41197, "fences");
        public static final class_6862<class_1792> FENCES_NETHER_BRICK = tag(class_7924.field_41197, "fences/nether_brick");
        public static final class_6862<class_1792> FENCES_WOODEN = tag(class_7924.field_41197, "fences/wooden");
        public static final class_6862<class_1792> GEMS = tag(class_7924.field_41197, "gems");
        public static final class_6862<class_1792> GEMS_DIAMOND = tag(class_7924.field_41197, "gems/diamond");
        public static final class_6862<class_1792> GEMS_EMERALD = tag(class_7924.field_41197, "gems/emerald");
        public static final class_6862<class_1792> GEMS_AMETHYST = tag(class_7924.field_41197, "gems/amethyst");
        public static final class_6862<class_1792> GEMS_LAPIS = tag(class_7924.field_41197, "gems/lapis");
        public static final class_6862<class_1792> GEMS_PRISMARINE = tag(class_7924.field_41197, "gems/prismarine");
        public static final class_6862<class_1792> GEMS_QUARTZ = tag(class_7924.field_41197, "gems/quartz");
        public static final class_6862<class_1792> GLASS = tag(class_7924.field_41197, "glass");
        public static final class_6862<class_1792> GLASS_BLACK = tag(class_7924.field_41197, "glass/black");
        public static final class_6862<class_1792> GLASS_BLUE = tag(class_7924.field_41197, "glass/blue");
        public static final class_6862<class_1792> GLASS_BROWN = tag(class_7924.field_41197, "glass/brown");
        public static final class_6862<class_1792> GLASS_COLORLESS = tag(class_7924.field_41197, "glass/colorless");
        public static final class_6862<class_1792> GLASS_CYAN = tag(class_7924.field_41197, "glass/cyan");
        public static final class_6862<class_1792> GLASS_GRAY = tag(class_7924.field_41197, "glass/gray");
        public static final class_6862<class_1792> GLASS_GREEN = tag(class_7924.field_41197, "glass/green");
        public static final class_6862<class_1792> GLASS_LIGHT_BLUE = tag(class_7924.field_41197, "glass/light_blue");
        public static final class_6862<class_1792> GLASS_LIGHT_GRAY = tag(class_7924.field_41197, "glass/light_gray");
        public static final class_6862<class_1792> GLASS_LIME = tag(class_7924.field_41197, "glass/lime");
        public static final class_6862<class_1792> GLASS_MAGENTA = tag(class_7924.field_41197, "glass/magenta");
        public static final class_6862<class_1792> GLASS_ORANGE = tag(class_7924.field_41197, "glass/orange");
        public static final class_6862<class_1792> GLASS_PINK = tag(class_7924.field_41197, "glass/pink");
        public static final class_6862<class_1792> GLASS_PURPLE = tag(class_7924.field_41197, "glass/purple");
        public static final class_6862<class_1792> GLASS_RED = tag(class_7924.field_41197, "glass/red");
        public static final class_6862<class_1792> GLASS_SILICA = tag(class_7924.field_41197, "glass/silica");
        public static final class_6862<class_1792> GLASS_TINTED = tag(class_7924.field_41197, "glass/tinted");
        public static final class_6862<class_1792> GLASS_WHITE = tag(class_7924.field_41197, "glass/white");
        public static final class_6862<class_1792> GLASS_YELLOW = tag(class_7924.field_41197, "glass/yellow");
        public static final class_6862<class_1792> GLASS_PANES = tag(class_7924.field_41197, "glass_panes");
        public static final class_6862<class_1792> GLASS_PANES_BLACK = tag(class_7924.field_41197, "glass_panes/black");
        public static final class_6862<class_1792> GLASS_PANES_BLUE = tag(class_7924.field_41197, "glass_panes/blue");
        public static final class_6862<class_1792> GLASS_PANES_BROWN = tag(class_7924.field_41197, "glass_panes/brown");
        public static final class_6862<class_1792> GLASS_PANES_COLORLESS = tag(class_7924.field_41197, "glass_panes/colorless");
        public static final class_6862<class_1792> GLASS_PANES_CYAN = tag(class_7924.field_41197, "glass_panes/cyan");
        public static final class_6862<class_1792> GLASS_PANES_GRAY = tag(class_7924.field_41197, "glass_panes/gray");
        public static final class_6862<class_1792> GLASS_PANES_GREEN = tag(class_7924.field_41197, "glass_panes/green");
        public static final class_6862<class_1792> GLASS_PANES_LIGHT_BLUE = tag(class_7924.field_41197, "glass_panes/light_blue");
        public static final class_6862<class_1792> GLASS_PANES_LIGHT_GRAY = tag(class_7924.field_41197, "glass_panes/light_gray");
        public static final class_6862<class_1792> GLASS_PANES_LIME = tag(class_7924.field_41197, "glass_panes/lime");
        public static final class_6862<class_1792> GLASS_PANES_MAGENTA = tag(class_7924.field_41197, "glass_panes/magenta");
        public static final class_6862<class_1792> GLASS_PANES_ORANGE = tag(class_7924.field_41197, "glass_panes/orange");
        public static final class_6862<class_1792> GLASS_PANES_PINK = tag(class_7924.field_41197, "glass_panes/pink");
        public static final class_6862<class_1792> GLASS_PANES_PURPLE = tag(class_7924.field_41197, "glass_panes/purple");
        public static final class_6862<class_1792> GLASS_PANES_RED = tag(class_7924.field_41197, "glass_panes/red");
        public static final class_6862<class_1792> GLASS_PANES_WHITE = tag(class_7924.field_41197, "glass_panes/white");
        public static final class_6862<class_1792> GLASS_PANES_YELLOW = tag(class_7924.field_41197, "glass_panes/yellow");
        public static final class_6862<class_1792> GRAVEL = tag(class_7924.field_41197, "gravel");
        public static final class_6862<class_1792> GUNPOWDER = tag(class_7924.field_41197, "gunpowder");
        public static final class_6862<class_1792> HEADS = tag(class_7924.field_41197, "heads");
        public static final class_6862<class_1792> INGOTS = tag(class_7924.field_41197, "ingots");
        public static final class_6862<class_1792> INGOTS_BRICK = tag(class_7924.field_41197, "ingots/brick");
        public static final class_6862<class_1792> INGOTS_COPPER = tag(class_7924.field_41197, "ingots/copper");
        public static final class_6862<class_1792> INGOTS_GOLD = tag(class_7924.field_41197, "ingots/gold");
        public static final class_6862<class_1792> INGOTS_IRON = tag(class_7924.field_41197, "ingots/iron");
        public static final class_6862<class_1792> INGOTS_NETHERITE = tag(class_7924.field_41197, "ingots/netherite");
        public static final class_6862<class_1792> INGOTS_NETHER_BRICK = tag(class_7924.field_41197, "ingots/nether_brick");
        public static final class_6862<class_1792> LEATHER = tag(class_7924.field_41197, "leather");
        public static final class_6862<class_1792> MUSHROOMS = tag(class_7924.field_41197, "mushrooms");
        public static final class_6862<class_1792> NETHER_STARS = tag(class_7924.field_41197, "nether_stars");
        public static final class_6862<class_1792> NETHERRACK = tag(class_7924.field_41197, "netherrack");
        public static final class_6862<class_1792> NUGGETS = tag(class_7924.field_41197, "nuggets");
        public static final class_6862<class_1792> NUGGETS_GOLD = tag(class_7924.field_41197, "nuggets/gold");
        public static final class_6862<class_1792> NUGGETS_IRON = tag(class_7924.field_41197, "nuggets/iron");
        public static final class_6862<class_1792> OBSIDIAN = tag(class_7924.field_41197, "obsidian");
        public static final class_6862<class_1792> ORE_BEARING_GROUND_DEEPSLATE = tag(class_7924.field_41197, "ore_bearing_ground/deepslate");
        public static final class_6862<class_1792> ORE_BEARING_GROUND_NETHERRACK = tag(class_7924.field_41197, "ore_bearing_ground/netherrack");
        public static final class_6862<class_1792> ORE_BEARING_GROUND_STONE = tag(class_7924.field_41197, "ore_bearing_ground/stone");
        public static final class_6862<class_1792> ORE_RATES_DENSE = tag(class_7924.field_41197, "ore_rates/dense");
        public static final class_6862<class_1792> ORE_RATES_SINGULAR = tag(class_7924.field_41197, "ore_rates/singular");
        public static final class_6862<class_1792> ORE_RATES_SPARSE = tag(class_7924.field_41197, "ore_rates/sparse");
        public static final class_6862<class_1792> ORES = tag(class_7924.field_41197, "ores");
        public static final class_6862<class_1792> ORES_COAL = tag(class_7924.field_41197, "ores/coal");
        public static final class_6862<class_1792> ORES_COPPER = tag(class_7924.field_41197, "ores/copper");
        public static final class_6862<class_1792> ORES_DIAMOND = tag(class_7924.field_41197, "ores/diamond");
        public static final class_6862<class_1792> ORES_EMERALD = tag(class_7924.field_41197, "ores/emerald");
        public static final class_6862<class_1792> ORES_GOLD = tag(class_7924.field_41197, "ores/gold");
        public static final class_6862<class_1792> ORES_IRON = tag(class_7924.field_41197, "ores/iron");
        public static final class_6862<class_1792> ORES_LAPIS = tag(class_7924.field_41197, "ores/lapis");
        public static final class_6862<class_1792> ORES_NETHERITE_SCRAP = tag(class_7924.field_41197, "ores/netherite_scrap");
        public static final class_6862<class_1792> ORES_QUARTZ = tag(class_7924.field_41197, "ores/quartz");
        public static final class_6862<class_1792> ORES_REDSTONE = tag(class_7924.field_41197, "ores/redstone");
        public static final class_6862<class_1792> ORES_IN_GROUND_DEEPSLATE = tag(class_7924.field_41197, "ores_in_ground/deepslate");
        public static final class_6862<class_1792> ORES_IN_GROUND_NETHERRACK = tag(class_7924.field_41197, "ores_in_ground/netherrack");
        public static final class_6862<class_1792> ORES_IN_GROUND_STONE = tag(class_7924.field_41197, "ores_in_ground/stone");
        public static final class_6862<class_1792> RAW_MATERIALS = tag(class_7924.field_41197, "raw_materials");
        public static final class_6862<class_1792> RAW_MATERIALS_COPPER = tag(class_7924.field_41197, "raw_materials/copper");
        public static final class_6862<class_1792> RAW_MATERIALS_GOLD = tag(class_7924.field_41197, "raw_materials/gold");
        public static final class_6862<class_1792> RAW_MATERIALS_IRON = tag(class_7924.field_41197, "raw_materials/iron");
        public static final class_6862<class_1792> RODS = tag(class_7924.field_41197, "rods");
        public static final class_6862<class_1792> RODS_BLAZE = tag(class_7924.field_41197, "rods/blaze");
        public static final class_6862<class_1792> RODS_WOODEN = tag(class_7924.field_41197, "rods/wooden");
        public static final class_6862<class_1792> SAND = tag(class_7924.field_41197, "sand");
        public static final class_6862<class_1792> SAND_COLORLESS = tag(class_7924.field_41197, "sand/colorless");
        public static final class_6862<class_1792> SAND_RED = tag(class_7924.field_41197, "sand/red");
        public static final class_6862<class_1792> SANDSTONE = tag(class_7924.field_41197, "sandstone");
        public static final class_6862<class_1792> SEEDS = tag(class_7924.field_41197, "seeds");
        public static final class_6862<class_1792> SEEDS_BEETROOT = tag(class_7924.field_41197, "seeds/beetroot");
        public static final class_6862<class_1792> SEEDS_MELON = tag(class_7924.field_41197, "seeds/melon");
        public static final class_6862<class_1792> SEEDS_PUMPKIN = tag(class_7924.field_41197, "seeds/pumpkin");
        public static final class_6862<class_1792> SEEDS_WHEAT = tag(class_7924.field_41197, "seeds/wheat");
        public static final class_6862<class_1792> SHEARS = tag(class_7924.field_41197, "shears");
        public static final class_6862<class_1792> SLIMEBALLS = tag(class_7924.field_41197, "slimeballs");
        public static final class_6862<class_1792> STAINED_GLASS = tag(class_7924.field_41197, "stained_glass");
        public static final class_6862<class_1792> STAINED_GLASS_PANES = tag(class_7924.field_41197, "stained_glass_panes");
        public static final class_6862<class_1792> STONE = tag(class_7924.field_41197, "stone");
        public static final class_6862<class_1792> STORAGE_BLOCKS = tag(class_7924.field_41197, "storage_blocks");
        public static final class_6862<class_1792> STORAGE_BLOCKS_AMETHYST = tag(class_7924.field_41197, "storage_blocks/amethyst");
        public static final class_6862<class_1792> STORAGE_BLOCKS_COAL = tag(class_7924.field_41197, "storage_blocks/coal");
        public static final class_6862<class_1792> STORAGE_BLOCKS_COPPER = tag(class_7924.field_41197, "storage_blocks/copper");
        public static final class_6862<class_1792> STORAGE_BLOCKS_DIAMOND = tag(class_7924.field_41197, "storage_blocks/diamond");
        public static final class_6862<class_1792> STORAGE_BLOCKS_EMERALD = tag(class_7924.field_41197, "storage_blocks/emerald");
        public static final class_6862<class_1792> STORAGE_BLOCKS_GOLD = tag(class_7924.field_41197, "storage_blocks/gold");
        public static final class_6862<class_1792> STORAGE_BLOCKS_IRON = tag(class_7924.field_41197, "storage_blocks/iron");
        public static final class_6862<class_1792> STORAGE_BLOCKS_LAPIS = tag(class_7924.field_41197, "storage_blocks/lapis");
        public static final class_6862<class_1792> STORAGE_BLOCKS_NETHERITE = tag(class_7924.field_41197, "storage_blocks/netherite");
        public static final class_6862<class_1792> STORAGE_BLOCKS_QUARTZ = tag(class_7924.field_41197, "storage_blocks/quartz");
        public static final class_6862<class_1792> STORAGE_BLOCKS_RAW_COPPER = tag(class_7924.field_41197, "storage_blocks/raw_copper");
        public static final class_6862<class_1792> STORAGE_BLOCKS_RAW_GOLD = tag(class_7924.field_41197, "storage_blocks/raw_gold");
        public static final class_6862<class_1792> STORAGE_BLOCKS_RAW_IRON = tag(class_7924.field_41197, "storage_blocks/raw_iron");
        public static final class_6862<class_1792> STORAGE_BLOCKS_REDSTONE = tag(class_7924.field_41197, "storage_blocks/redstone");
        public static final class_6862<class_1792> STRING = tag(class_7924.field_41197, "string");
        public static final class_6862<class_1792> TOOLS = tag(class_7924.field_41197, "tools");
        public static final class_6862<class_1792> TOOLS_SHIELDS = tag(class_7924.field_41197, "tools/shields");
        public static final class_6862<class_1792> TOOLS_BOWS = tag(class_7924.field_41197, "tools/bows");
        public static final class_6862<class_1792> TOOLS_CROSSBOWS = tag(class_7924.field_41197, "tools/crossbows");
        public static final class_6862<class_1792> TOOLS_FISHING_RODS = tag(class_7924.field_41197, "tools/fishing_rods");
        public static final class_6862<class_1792> TOOLS_TRIDENTS = tag(class_7924.field_41197, "tools/tridents");
        public static final class_6862<class_1792> ARMORS = tag(class_7924.field_41197, "armors");
        public static final class_6862<class_1792> ARMORS_HELMETS = tag(class_7924.field_41197, "armors/helmets");
        public static final class_6862<class_1792> ARMORS_CHESTPLATES = tag(class_7924.field_41197, "armors/chestplates");
        public static final class_6862<class_1792> ARMORS_LEGGINGS = tag(class_7924.field_41197, "armors/leggings");
        public static final class_6862<class_1792> ARMORS_BOOTS = tag(class_7924.field_41197, "armors/boots");

        private Items() {}
    }

    /** 流体标签（{@code minecraft:fluid} 注册表）。 上游 2 条。 */
    public static final class Fluids
    {
        public static final class_6862<class_3611> MILK = tag(class_7924.field_41270, "milk");
        public static final class_6862<class_3611> GASEOUS = tag(class_7924.field_41270, "gaseous");

        private Fluids() {}
    }

    /** 生物群系标签（{@code minecraft:worldgen/biome} 注册表）。 上游 46 条。 */
    public static final class Biomes
    {
        public static final class_6862<class_1959> IS_HOT = tag(class_7924.field_41236, "is_hot");
        public static final class_6862<class_1959> IS_HOT_OVERWORLD = tag(class_7924.field_41236, "is_hot/overworld");
        public static final class_6862<class_1959> IS_HOT_NETHER = tag(class_7924.field_41236, "is_hot/nether");
        public static final class_6862<class_1959> IS_HOT_END = tag(class_7924.field_41236, "is_hot/end");
        public static final class_6862<class_1959> IS_COLD = tag(class_7924.field_41236, "is_cold");
        public static final class_6862<class_1959> IS_COLD_OVERWORLD = tag(class_7924.field_41236, "is_cold/overworld");
        public static final class_6862<class_1959> IS_COLD_NETHER = tag(class_7924.field_41236, "is_cold/nether");
        public static final class_6862<class_1959> IS_COLD_END = tag(class_7924.field_41236, "is_cold/end");
        public static final class_6862<class_1959> IS_SPARSE = tag(class_7924.field_41236, "is_sparse");
        public static final class_6862<class_1959> IS_SPARSE_OVERWORLD = tag(class_7924.field_41236, "is_sparse/overworld");
        public static final class_6862<class_1959> IS_SPARSE_NETHER = tag(class_7924.field_41236, "is_sparse/nether");
        public static final class_6862<class_1959> IS_SPARSE_END = tag(class_7924.field_41236, "is_sparse/end");
        public static final class_6862<class_1959> IS_DENSE = tag(class_7924.field_41236, "is_dense");
        public static final class_6862<class_1959> IS_DENSE_OVERWORLD = tag(class_7924.field_41236, "is_dense/overworld");
        public static final class_6862<class_1959> IS_DENSE_NETHER = tag(class_7924.field_41236, "is_dense/nether");
        public static final class_6862<class_1959> IS_DENSE_END = tag(class_7924.field_41236, "is_dense/end");
        public static final class_6862<class_1959> IS_WET = tag(class_7924.field_41236, "is_wet");
        public static final class_6862<class_1959> IS_WET_OVERWORLD = tag(class_7924.field_41236, "is_wet/overworld");
        public static final class_6862<class_1959> IS_WET_NETHER = tag(class_7924.field_41236, "is_wet/nether");
        public static final class_6862<class_1959> IS_WET_END = tag(class_7924.field_41236, "is_wet/end");
        public static final class_6862<class_1959> IS_DRY = tag(class_7924.field_41236, "is_dry");
        public static final class_6862<class_1959> IS_DRY_OVERWORLD = tag(class_7924.field_41236, "is_dry/overworld");
        public static final class_6862<class_1959> IS_DRY_NETHER = tag(class_7924.field_41236, "is_dry/nether");
        public static final class_6862<class_1959> IS_DRY_END = tag(class_7924.field_41236, "is_dry/end");
        public static final class_6862<class_1959> IS_CONIFEROUS = tag(class_7924.field_41236, "is_coniferous");
        public static final class_6862<class_1959> IS_SPOOKY = tag(class_7924.field_41236, "is_spooky");
        public static final class_6862<class_1959> IS_DEAD = tag(class_7924.field_41236, "is_dead");
        public static final class_6862<class_1959> IS_LUSH = tag(class_7924.field_41236, "is_lush");
        public static final class_6862<class_1959> IS_MUSHROOM = tag(class_7924.field_41236, "is_mushroom");
        public static final class_6862<class_1959> IS_MAGICAL = tag(class_7924.field_41236, "is_magical");
        public static final class_6862<class_1959> IS_RARE = tag(class_7924.field_41236, "is_rare");
        public static final class_6862<class_1959> IS_PLATEAU = tag(class_7924.field_41236, "is_plateau");
        public static final class_6862<class_1959> IS_MODIFIED = tag(class_7924.field_41236, "is_modified");
        public static final class_6862<class_1959> IS_WATER = tag(class_7924.field_41236, "is_water");
        public static final class_6862<class_1959> IS_DESERT = tag(class_7924.field_41236, "is_desert");
        public static final class_6862<class_1959> IS_PLAINS = tag(class_7924.field_41236, "is_plains");
        public static final class_6862<class_1959> IS_SWAMP = tag(class_7924.field_41236, "is_swamp");
        public static final class_6862<class_1959> IS_SANDY = tag(class_7924.field_41236, "is_sandy");
        public static final class_6862<class_1959> IS_SNOWY = tag(class_7924.field_41236, "is_snowy");
        public static final class_6862<class_1959> IS_WASTELAND = tag(class_7924.field_41236, "is_wasteland");
        public static final class_6862<class_1959> IS_VOID = tag(class_7924.field_41236, "is_void");
        public static final class_6862<class_1959> IS_UNDERGROUND = tag(class_7924.field_41236, "is_underground");
        public static final class_6862<class_1959> IS_CAVE = tag(class_7924.field_41236, "is_cave");
        public static final class_6862<class_1959> IS_PEAK = tag(class_7924.field_41236, "is_peak");
        public static final class_6862<class_1959> IS_SLOPE = tag(class_7924.field_41236, "is_slope");
        public static final class_6862<class_1959> IS_MOUNTAIN = tag(class_7924.field_41236, "is_mountain");

        private Biomes() {}
    }
}
