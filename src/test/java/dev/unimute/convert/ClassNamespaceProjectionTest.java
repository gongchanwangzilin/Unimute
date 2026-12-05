package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 官方名 → intermediary 的类级投影：{@code libs/maps/official-mojmap-intermediary-*.tiny} 里的
 * {@code mojmap} 列终于被读到了（表头 {@code official mojmap intermediary}）。
 *
 * <p>为什么这条要单独钉：45 件语料里有 1634 条拒绝的原文是「本次索引是 intermediary 命名且没有
 * mojmap↔intermediary 投影可查」——表一直在仓里，只是没人读那一列。用例取真实表里的真名字
 * （`Entity`、`Font$StringRenderOutput` 都是拒绝原文里点过名的目标），并配一条「表里没有就返回空」的
 * 反向断言：<b>查不到不许退原名</b>，退原名正是那 1634 条被读成「目标不存在」的形态。
 */
class ClassNamespaceProjectionTest {

    @Test
    void shippedTableProjectsOfficialNamesToTheRuntimeNamespace() {
        assertEquals(
                Optional.of("net/minecraft/class_1297"),
                ClassNamespaceProjection.projectClass("net.minecraft.world.entity.Entity"),
                "Entity → class_1297：offical→intermediary 那一列必须真的被读到");
        assertEquals(
                Optional.of("net/minecraft/class_327$class_5232"),
                ClassNamespaceProjection.projectClass("net.minecraft.client.gui.Font$StringRenderOutput"),
                "内嵌类的 `$` 形态要原样保留结构，只换命名空间");
        assertEquals(
                Optional.of("net/minecraft/class_6396"),
                ClassNamespaceProjection.projectClass("net.minecraft.SystemReport"),
                "SystemReport 是 Jade / patchouli 拒绝原文里点过名的那个目标");
    }

    @Test
    void unknownNameStaysUnknownInsteadOfBeingHandedBackAsIs() {
        assertTrue(
                ClassNamespaceProjection.projectClass("net.minecraft.NotAVanillaClass").isEmpty(),
                "表里没有的名字必须返回空：退原名会让下游把「我们查不到」读成「它就叫这个」");
        assertTrue(
                ClassNamespaceProjection.projectClass("com/example/ModOwnClass").isEmpty(),
                "模组自有类本来就不在这张表里，同样返回空，不猜");
    }
}
