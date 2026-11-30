package net.fabricmc.fabric.api.tag.convention.v1;

import net.minecraft.class_1792;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraft.class_7924;

/**
 * 物品标签（对标 Fabric API 0.92.12 的 {@code net.fabricmc.fabric.api.tag.convention.v1.ConventionalItemTags}）。
 *
 * <p><b>取值来源</b>：字段名与标签路径逐条从真实制品
 * {@code fabric-api-0.92.12+1.20.1.jar} 内 {@code META-INF/jars/fabric-convention-tags-v1-0.92.12.jar}
 * 的 {@code <clinit>} 抄出——每条都是 {@code ldc "<path>"} → {@code register(String)}
 * → {@code putstatic 字段}，机读得到。链式别名（{@code getstatic A; putstatic B}）
 * 也按同一条字节码读成 {@code B = A}，不靠记忆。
 *
 * <p><b>为什么必须是真值</b>：这些常量在模组的 {@code <clinit>} 里被读进字段、
 * 被 {@code ==} 比较、被当集合键。{@code null} 会让模组类初始化当场 NPE；
 * 每次 {@code new} 会让 {@code ==} 永假——两种都表现成「模组默默不生效」。
 *
 * <p><b>命名空间</b>：物品标签是 {@code c:} 命名空间（上游 {@code register} 里就是
 * {@code new Identifier("c", path)}）。注册表键取原版 {@code class_7924} 的静态字段（同一个对象）。
 */
public final class ConventionalItemTags {

    private ConventionalItemTags() {}

    /** {@code c:<path>} 的标签键；注册表键由调用方给（上游每个类各写一遍，收处一处）。 */
    private static <T> class_6862<T> register(class_5321<? extends class_2378<T>> registry, String path) {
        return class_6862.method_40092(registry, new class_2960("c", path));
    }

    public static final class_6862<class_1792> SHEARS = register(class_7924.field_41197, "shears");

    public static final class_6862<class_1792> SPEARS = register(class_7924.field_41197, "spears");

    public static final class_6862<class_1792> BOWS = register(class_7924.field_41197, "bows");

    public static final class_6862<class_1792> SHIELDS = register(class_7924.field_41197, "shields");

    public static final class_6862<class_1792> DUSTS = register(class_7924.field_41197, "dusts");

    public static final class_6862<class_1792> GEMS = register(class_7924.field_41197, "gems");

    public static final class_6862<class_1792> INGOTS = register(class_7924.field_41197, "ingots");

    public static final class_6862<class_1792> NUGGETS = register(class_7924.field_41197, "nuggets");

    public static final class_6862<class_1792> ORES = register(class_7924.field_41197, "ores");

    public static final class_6862<class_1792> RAW_ORES = register(class_7924.field_41197, "raw_ores");

    public static final class_6862<class_1792> IRON_INGOTS = register(class_7924.field_41197, "iron_ingots");

    public static final class_6862<class_1792> RAW_IRON_ORES = register(class_7924.field_41197, "raw_iron_ores");

    public static final class_6862<class_1792> RAW_IRON_BLOCKS = register(class_7924.field_41197, "raw_iron_blocks");

    public static final class_6862<class_1792> RAW_GOLD_ORES = register(class_7924.field_41197, "raw_gold_ores");

    public static final class_6862<class_1792> RAW_GOLD_BLOCKS = register(class_7924.field_41197, "raw_gold_blocks");

    public static final class_6862<class_1792> GOLD_INGOTS = register(class_7924.field_41197, "gold_ingots");

    public static final class_6862<class_1792> REDSTONE_DUSTS = register(class_7924.field_41197, "redstone_dusts");

    public static final class_6862<class_1792> COPPER_INGOTS = register(class_7924.field_41197, "copper_ingots");

    public static final class_6862<class_1792> RAW_COPPER_ORES = register(class_7924.field_41197, "raw_copper_ores");

    public static final class_6862<class_1792> RAW_COPPER_BLOCKS = register(class_7924.field_41197, "raw_copper_blocks");

    public static final class_6862<class_1792> NETHERITE_INGOTS = register(class_7924.field_41197, "netherite_ingots");

    public static final class_6862<class_1792> QUARTZ_ORES = register(class_7924.field_41197, "quartz_ores");

    public static final class_6862<class_1792> QUARTZ = register(class_7924.field_41197, "quartz");

    public static final class_6862<class_1792> LAPIS = register(class_7924.field_41197, "lapis");

    public static final class_6862<class_1792> DIAMONDS = register(class_7924.field_41197, "diamonds");

    public static final class_6862<class_1792> EMERALDS = register(class_7924.field_41197, "emeralds");

    public static final class_6862<class_1792> COAL = register(class_7924.field_41197, "coal");

    public static final class_6862<class_1792> FOODS = register(class_7924.field_41197, "foods");

    public static final class_6862<class_1792> POTIONS = register(class_7924.field_41197, "potions");

    public static final class_6862<class_1792> WATER_BUCKETS = register(class_7924.field_41197, "water_buckets");

    public static final class_6862<class_1792> ENTITY_WATER_BUCKETS = register(class_7924.field_41197, "entity_water_buckets");

    public static final class_6862<class_1792> LAVA_BUCKETS = register(class_7924.field_41197, "lava_buckets");

    public static final class_6862<class_1792> MILK_BUCKETS = register(class_7924.field_41197, "milk_buckets");

    public static final class_6862<class_1792> EMPTY_BUCKETS = register(class_7924.field_41197, "empty_buckets");

    public static final class_6862<class_1792> BOOKSHELVES = register(class_7924.field_41197, "bookshelves");

    public static final class_6862<class_1792> CHESTS = register(class_7924.field_41197, "chests");

    public static final class_6862<class_1792> GLASS_BLOCKS = register(class_7924.field_41197, "glass_blocks");

    public static final class_6862<class_1792> GLASS_PANES = register(class_7924.field_41197, "glass_panes");

    public static final class_6862<class_1792> SHULKER_BOXES = register(class_7924.field_41197, "shulker_boxes");

    public static final class_6862<class_1792> WOODEN_BARRELS = register(class_7924.field_41197, "wooden_barrels");

    public static final class_6862<class_1792> BUDDING_BLOCKS = register(class_7924.field_41197, "budding_blocks");

    public static final class_6862<class_1792> BUDS = register(class_7924.field_41197, "buds");

    public static final class_6862<class_1792> CLUSTERS = register(class_7924.field_41197, "clusters");

    public static final class_6862<class_1792> VILLAGER_JOB_SITES = register(class_7924.field_41197, "villager_job_sites");

    public static final class_6862<class_1792> SANDSTONE_BLOCKS = register(class_7924.field_41197, "sandstone_blocks");

    public static final class_6862<class_1792> SANDSTONE_SLABS = register(class_7924.field_41197, "sandstone_slabs");

    public static final class_6862<class_1792> SANDSTONE_STAIRS = register(class_7924.field_41197, "sandstone_stairs");

    public static final class_6862<class_1792> RED_SANDSTONE_BLOCKS = register(class_7924.field_41197, "red_sandstone_blocks");

    public static final class_6862<class_1792> RED_SANDSTONE_SLABS = register(class_7924.field_41197, "red_sandstone_slabs");

    public static final class_6862<class_1792> RED_SANDSTONE_STAIRS = register(class_7924.field_41197, "red_sandstone_stairs");

    public static final class_6862<class_1792> UNCOLORED_SANDSTONE_BLOCKS = register(class_7924.field_41197, "uncolored_sandstone_blocks");

    public static final class_6862<class_1792> UNCOLORED_SANDSTONE_SLABS = register(class_7924.field_41197, "uncolored_sandstone_slabs");

    public static final class_6862<class_1792> UNCOLORED_SANDSTONE_STAIRS = register(class_7924.field_41197, "uncolored_sandstone_stairs");

    public static final class_6862<class_1792> DYES = register(class_7924.field_41197, "dyes");

    public static final class_6862<class_1792> BLACK_DYES = register(class_7924.field_41197, "black_dyes");

    public static final class_6862<class_1792> BLUE_DYES = register(class_7924.field_41197, "blue_dyes");

    public static final class_6862<class_1792> BROWN_DYES = register(class_7924.field_41197, "brown_dyes");

    public static final class_6862<class_1792> CYAN_DYES = register(class_7924.field_41197, "cyan_dyes");

    public static final class_6862<class_1792> GRAY_DYES = register(class_7924.field_41197, "gray_dyes");

    public static final class_6862<class_1792> GREEN_DYES = register(class_7924.field_41197, "green_dyes");

    public static final class_6862<class_1792> LIGHT_BLUE_DYES = register(class_7924.field_41197, "light_blue_dyes");

    public static final class_6862<class_1792> LIGHT_GRAY_DYES = register(class_7924.field_41197, "light_gray_dyes");

    public static final class_6862<class_1792> LIME_DYES = register(class_7924.field_41197, "lime_dyes");

    public static final class_6862<class_1792> MAGENTA_DYES = register(class_7924.field_41197, "magenta_dyes");

    public static final class_6862<class_1792> ORANGE_DYES = register(class_7924.field_41197, "orange_dyes");

    public static final class_6862<class_1792> PINK_DYES = register(class_7924.field_41197, "pink_dyes");

    public static final class_6862<class_1792> PURPLE_DYES = register(class_7924.field_41197, "purple_dyes");

    public static final class_6862<class_1792> RED_DYES = register(class_7924.field_41197, "red_dyes");

    public static final class_6862<class_1792> WHITE_DYES = register(class_7924.field_41197, "white_dyes");

    public static final class_6862<class_1792> YELLOW_DYES = register(class_7924.field_41197, "yellow_dyes");

    public static final class_6862<class_1792> WATER_BUCKET = WATER_BUCKETS;

    public static final class_6862<class_1792> LAVA_BUCKET = LAVA_BUCKETS;

    public static final class_6862<class_1792> MILK_BUCKET = MILK_BUCKETS;

    public static final class_6862<class_1792> EMPTY_BUCKET = EMPTY_BUCKETS;

    public static final class_6862<class_1792> PICKAXES = register(class_7924.field_41197, "pickaxes");

    public static final class_6862<class_1792> SHOVELS = register(class_7924.field_41197, "shovels");

    public static final class_6862<class_1792> HOES = register(class_7924.field_41197, "hoes");

    public static final class_6862<class_1792> AXES = register(class_7924.field_41197, "axes");

    public static final class_6862<class_1792> SWORDS = register(class_7924.field_41197, "swords");

}
