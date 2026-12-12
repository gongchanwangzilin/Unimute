package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.depend.DependencyMappingResult;
import dev.unimute.depend.FabricDependencyMapper;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 依赖段从「不可对账」变成「可对账」：分母来自制品的原始声明，分子是承载 + 缺口（+ 留痕）。
 *
 * <p>对账单位是<b>原文的一行/一个块</b>：{@code fabric.mod.json} 的每个依赖段条目、{@code mods.toml} 的每个
 * {@code [[dependencies.<modid>]]} 块。{@code side}/{@code ordering} 是同一个块的子字段留痕，不是独立的声明点，
 * 因此既不进分母也不进分子——把它们算进分子只是为了凑平而改判据。
 *
 * <p>两条互补的判据缺一不可：相等时不抛（否则每个正常制品都会被判账不平），少一条时抛且点名段
 * （否则「一条声明既没承载也没进台账」还是查不出来）。
 */
class GapLedgerDependenciesReconcileTest {

    @Test
    void dependenciesSegmentBalancesWhenTheOriginalCountMatches() {
        UmIr.Mod ir = mod(3);
        GapLedger.DeclarationSurface surface = GapLedger.DeclarationSurface.of(
                Map.of(GapLedger.Segment.DEPENDENCIES, 3), Map.of());

        GapLedger.Reconciliation reconciliation = GapLedger.reconcile(ir, List.of(), surface);

        assertEquals(3, reconciliation.carried(), "三条依赖都进了 IR");
    }

    @Test
    void dependenciesShortfallThrowsAndNamesTheSegment() {
        UmIr.Mod ir = mod(3);
        GapLedger.DeclarationSurface surface = GapLedger.DeclarationSurface.of(
                Map.of(GapLedger.Segment.DEPENDENCIES, 4), Map.of());

        IllegalStateException thrown =
                assertThrows(IllegalStateException.class, () -> GapLedger.reconcile(ir, List.of(), surface));

        assertTrue(thrown.getMessage().contains("dependencies"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("原件 4 条"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("承载 3 条"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("差 1 条"), thrown.getMessage());
    }

    @Test
    void fabricDenominatorComesFromTheOriginalSections() throws Exception {
        JsonNode metadata = new ObjectMapper()
                .readTree("""
                {
                  "id": "examplemod",
                  "version": "1.0.0",
                  "depends": {"minecraft": "1.20.1", "fabricloader": ">=0.15.0"},
                  "breaks": {"othermod": "<1.0"}
                }
                """);

        DependencyMappingResult mapped = new FabricDependencyMapper().map(metadata);

        assertEquals(3, mapped.declaredPoints(), "depends 两条 + breaks 一条，原文就是三个依赖点");
        assertEquals(3, mapped.dependencies().size(), "三条都要承载，否则等式不成立");
    }

    @Test
    void aMalformedSectionCountsAsOnePointAndOneUnmapped() throws Exception {
        JsonNode metadata = new ObjectMapper()
                .readTree("""
                {"id": "examplemod", "version": "1.0.0", "depends": "minecraft"}
                """);

        DependencyMappingResult mapped = new FabricDependencyMapper().map(metadata);

        assertEquals(1, mapped.declaredPoints(), "整段写坏时它仍然是一个声明点");
        assertEquals(1, mapped.unmapped().size(), "这一个点落进未映射，等式才平");
        assertEquals(0, mapped.dependencies().size());
    }

    /** 一份只有依赖条数的 IR：内容与对账无关。 */
    private static UmIr.Mod mod(int dependencies) {
        List<UmIr.Dependency> deps = new java.util.ArrayList<>();
        for (int index = 0; index < dependencies; index++) {
            deps.add(new UmIr.Dependency(
                    "dep" + index,
                    UmIr.DependencyKind.REQUIRED,
                    "1.0",
                    new UmIr.Origin("FABRIC", "fabric.mod.json", "/depends/dep" + index)));
        }
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("example.jar", "0".repeat(64), 64L),
                new UmIr.Identity("examplemod", "1.0.0", "Example"),
                List.of(),
                List.of(),
                deps,
                List.of());
    }
}
