package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 夹带清单必须有产品入口把它交出去，而且形状要与依赖求值那一侧对齐。
 *
 * <p>来由：L5 接线 {@code DependencyGraph.resolve} 时只有 {@code collect(...)}，没有「谁夹带了什么」的读取口，
 * 于是它只能自己去解析 {@code outer!/inner} 字符串——那是同一条判据的第二份实现（AGENTS：
 * 「同一个能力有两个入口，产品走 A，测试走 B」）。所以这份清单由 {@link NestedModules} 出。
 *
 * <p>形状要求：键是外层制品文件名，值是「载荷 modId → 载荷版本」，正好是
 * {@code DependencySources.Candidate#bundled()} 的参数；没有夹带的外层也出现，值为空表。
 */
class NestedModulesBundledTest {

    @Test
    void bundledPayloadsAreGroupedByTheirOuterArtifact() {
        NestedModules.Result.Collected collected = new NestedModules.Result.Collected(
                List.of(
                        entry("outer.jar", "", "outermod"),
                        entry("outer.jar", "META-INF/jars/lib.jar", "libmod"),
                        entry("solo.jar", "", "solomod")),
                List.of());

        Map<String, Map<String, String>> bundled = collected.bundledByArtifact();

        assertEquals(
                Map.of("libmod", "1.4.2"),
                bundled.get("outer.jar"),
                "夹带项必须挂在外层制品名下");
        assertEquals(Map.of(), bundled.get("solo.jar"), "没有夹带的外层也要出现，值为空表");
        assertTrue(bundled.keySet().containsAll(List.of("outer.jar", "solo.jar")), bundled.keySet().toString());
    }

    @Test
    void topLevelModsAreNeverListedAsTheirOwnPayload() {
        NestedModules.Result.Collected collected = new NestedModules.Result.Collected(
                List.of(entry("outer.jar", "", "outermod")), List.of());

        assertEquals(
                Map.of("outer.jar", Map.of()),
                collected.bundledByArtifact(),
                "顶层自己不是夹带载荷——把自己算进去会让依赖被自己满足");
    }

    private static NestedModules.Entry entry(String outer, String innerPath, String modId) {
        UmIr.Mod ir = new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(innerPath.isEmpty() ? outer : innerPath, "0".repeat(64), 64L),
                new UmIr.Identity(modId, "1.4.2", null),
                List.of(),
                List.of(),
                List.of(),
                List.of());
        return new NestedModules.Entry(
                outer, innerPath, "fabric.mod.json", "{}", LoaderClaims.Format.FABRIC, ir);
    }
}
