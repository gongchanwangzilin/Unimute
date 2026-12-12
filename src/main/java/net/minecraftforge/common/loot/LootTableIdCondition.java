package net.minecraftforge.common.loot;

import net.minecraft.class_2960;

/**
 * 「表 id 拿不到」时用的哨兵值（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.common.loot.LootTableIdCondition}）。
 *
 * <p><b>本笔只交这一个字段</b>，因为它是跨栏契约：Forge 给原版 {@code LootContext}（{@code class_47}）补的
 * {@code getQueriedLootTableId()} 在查不到表时**返回这个常量，而不是 {@code null}**，而
 * {@code LootTableIdCondition#test} 的整条判据就是 {@code getQueriedLootTableId().equals(target)}。
 * 「getter 永不返回 null」是「拿不到表 id ⇒ {@code test} 返回 {@code false}」这条语义成立的全部依据，
 * 所以字段名与描述符（{@code Lnet/minecraft/class_2960;}）必须先钉死，补丁体才能引用。
 *
 * <p>取值照上游 {@code <clinit>} 原文：{@code new ResourceLocation("forge", "unknown_loot_table")}。
 *
 * <p><b>还没交的部分</b>（等 {@code class_47} 的补丁成员到位后同批补齐，不在这里留半截）：
 * {@code LOOT_TABLE_ID}（{@code LootItemConditionType} 常量）、{@code test(LootContext)}（两句字节码）、
 * {@code builder(ResourceLocation)}、{@code $Builder}、{@code $Serializer}。这条依赖已合并成一条需求单
 * 转给 UNIM-118（阻塞点：{@code LootContext#getQueriedLootTableId()}）。
 */
public final class LootTableIdCondition {

    /** 「查不到表 id」的哨兵值；原版 {@code LootContext} 的补丁 getter 在缺失时返回它。 */
    public static final class_2960 UNKNOWN_LOOT_TABLE = new class_2960("forge", "unknown_loot_table");

    private LootTableIdCondition() {
    }
}
