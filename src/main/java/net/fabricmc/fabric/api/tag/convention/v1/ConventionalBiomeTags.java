package net.fabricmc.fabric.api.tag.convention.v1;

import net.minecraft.class_1959;
import net.minecraft.class_2378;
import net.minecraft.class_2960;
import net.minecraft.class_5321;
import net.minecraft.class_6862;
import net.minecraft.class_7924;

/**
 * 生物群系标签（对标 Fabric API 0.92.12 的 {@code net.fabricmc.fabric.api.tag.convention.v1.ConventionalBiomeTags}）。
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
 * <p><b>命名空间</b>：生物群系标签是 {@code c:} 命名空间（上游 {@code register} 里就是
 * {@code new Identifier("c", path)}）。注册表键取原版 {@code class_7924} 的静态字段（同一个对象）。
 */
public final class ConventionalBiomeTags {

    private ConventionalBiomeTags() {}

    /** {@code c:<path>} 的标签键；注册表键由调用方给（上游每个类各写一遍，收处一处）。 */
    private static <T> class_6862<T> register(class_5321<? extends class_2378<T>> registry, String path) {
        return class_6862.method_40092(registry, new class_2960("c", path));
    }

    public static final class_6862<class_1959> IN_OVERWORLD = register(class_7924.field_41236, "in_overworld");

    public static final class_6862<class_1959> IN_THE_END = register(class_7924.field_41236, "in_the_end");

    public static final class_6862<class_1959> IN_NETHER = register(class_7924.field_41236, "in_nether");

    public static final class_6862<class_1959> TAIGA = register(class_7924.field_41236, "taiga");

    public static final class_6862<class_1959> EXTREME_HILLS = register(class_7924.field_41236, "extreme_hills");

    public static final class_6862<class_1959> WINDSWEPT = register(class_7924.field_41236, "windswept");

    public static final class_6862<class_1959> JUNGLE = register(class_7924.field_41236, "jungle");

    public static final class_6862<class_1959> MESA = register(class_7924.field_41236, "mesa");

    public static final class_6862<class_1959> PLAINS = register(class_7924.field_41236, "plains");

    public static final class_6862<class_1959> SAVANNA = register(class_7924.field_41236, "savanna");

    public static final class_6862<class_1959> ICY = register(class_7924.field_41236, "icy");

    public static final class_6862<class_1959> AQUATIC_ICY = register(class_7924.field_41236, "aquatic_icy");

    public static final class_6862<class_1959> BEACH = register(class_7924.field_41236, "beach");

    public static final class_6862<class_1959> FOREST = register(class_7924.field_41236, "forest");

    public static final class_6862<class_1959> BIRCH_FOREST = register(class_7924.field_41236, "birch_forest");

    public static final class_6862<class_1959> OCEAN = register(class_7924.field_41236, "ocean");

    public static final class_6862<class_1959> DESERT = register(class_7924.field_41236, "desert");

    public static final class_6862<class_1959> RIVER = register(class_7924.field_41236, "river");

    public static final class_6862<class_1959> SWAMP = register(class_7924.field_41236, "swamp");

    public static final class_6862<class_1959> MUSHROOM = register(class_7924.field_41236, "mushroom");

    public static final class_6862<class_1959> UNDERGROUND = register(class_7924.field_41236, "underground");

    public static final class_6862<class_1959> MOUNTAIN = register(class_7924.field_41236, "mountain");

    public static final class_6862<class_1959> CLIMATE_HOT = register(class_7924.field_41236, "climate_hot");

    public static final class_6862<class_1959> CLIMATE_TEMPERATE = register(class_7924.field_41236, "climate_temperate");

    public static final class_6862<class_1959> CLIMATE_COLD = register(class_7924.field_41236, "climate_cold");

    public static final class_6862<class_1959> CLIMATE_WET = register(class_7924.field_41236, "climate_wet");

    public static final class_6862<class_1959> CLIMATE_DRY = register(class_7924.field_41236, "climate_dry");

    public static final class_6862<class_1959> VEGETATION_SPARSE = register(class_7924.field_41236, "vegetation_sparse");

    public static final class_6862<class_1959> VEGETATION_DENSE = register(class_7924.field_41236, "vegetation_dense");

    public static final class_6862<class_1959> TREE_CONIFEROUS = register(class_7924.field_41236, "tree_coniferous");

    public static final class_6862<class_1959> TREE_SAVANNA = register(class_7924.field_41236, "tree_savanna");

    public static final class_6862<class_1959> TREE_JUNGLE = register(class_7924.field_41236, "tree_jungle");

    public static final class_6862<class_1959> TREE_DECIDUOUS = register(class_7924.field_41236, "tree_deciduous");

    public static final class_6862<class_1959> VOID = register(class_7924.field_41236, "void");

    public static final class_6862<class_1959> MOUNTAIN_PEAK = register(class_7924.field_41236, "mountain_peak");

    public static final class_6862<class_1959> MOUNTAIN_SLOPE = register(class_7924.field_41236, "mountain_slope");

    public static final class_6862<class_1959> AQUATIC = register(class_7924.field_41236, "aquatic");

    public static final class_6862<class_1959> WASTELAND = register(class_7924.field_41236, "wasteland");

    public static final class_6862<class_1959> DEAD = register(class_7924.field_41236, "dead");

    public static final class_6862<class_1959> FLORAL = register(class_7924.field_41236, "floral");

    public static final class_6862<class_1959> SNOWY = register(class_7924.field_41236, "snowy");

    public static final class_6862<class_1959> BADLANDS = register(class_7924.field_41236, "badlands");

    public static final class_6862<class_1959> CAVES = register(class_7924.field_41236, "caves");

    public static final class_6862<class_1959> END_ISLANDS = register(class_7924.field_41236, "end_islands");

    public static final class_6862<class_1959> NETHER_FORESTS = register(class_7924.field_41236, "nether_forests");

    public static final class_6862<class_1959> SNOWY_PLAINS = register(class_7924.field_41236, "snowy_plains");

    public static final class_6862<class_1959> STONY_SHORES = register(class_7924.field_41236, "stony_shores");

    public static final class_6862<class_1959> FLOWER_FORESTS = register(class_7924.field_41236, "flower_forests");

    public static final class_6862<class_1959> DEEP_OCEAN = register(class_7924.field_41236, "deep_ocean");

    public static final class_6862<class_1959> SHALLOW_OCEAN = register(class_7924.field_41236, "shallow_ocean");

}
