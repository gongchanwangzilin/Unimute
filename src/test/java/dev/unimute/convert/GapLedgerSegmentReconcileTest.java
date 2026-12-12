package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 逐段对账的正反两面：分母来自原件清单，分子来自 IR 与台账，差一条就抛。
 *
 * <p>来由：原来的 {@code reconcile} 把声明总数写成 {@code carried + gaps.size()}，于是那条
 * 「差 ≠ 0 就抛」的不变量恒等于 0——判据从上线起没生效过。现在分母由转换器读原件时数，
 * 分子从 IR 现数，两侧来源不同，才有校验力。
 *
 * <p>三条必须能失败的形态：某段原件比「承载 + 缺口 + 留痕」多一条（＝一条声明既没承载也没进台账）、
 * 少一条（＝多记了账）、以及根本给不出分母的段（必须标「不可对账」并进启动摘要，不许静默通过）。
 */
class GapLedgerSegmentReconcileTest {

    @Test
    void equalCountsPassForEverySegment() {
        UmIr.Mod ir = mod(1, 1, 1);
        GapLedger.DeclarationSurface surface = surface(
                Map.of(
                        GapLedger.Segment.ENTRYPOINTS, 1,
                        GapLedger.Segment.DEPENDENCIES, 1,
                        GapLedger.Segment.MIXIN_CONFIGS, 1),
                Map.of());

        GapLedger.Reconciliation reconciliation = GapLedger.reconcile(ir, List.of(), surface);

        assertEquals(3, reconciliation.carried(), "承载条数是入口点 + 依赖 + mixin 配置");
        assertEquals(0, reconciliation.gaps());
    }

    @Test
    void entrypointMissingFromBothSidesThrows() {
        UmIr.Mod ir = mod(1, 1, 1);
        GapLedger.DeclarationSurface surface = surface(
                Map.of(
                        GapLedger.Segment.ENTRYPOINTS, 2,
                        GapLedger.Segment.DEPENDENCIES, 1,
                        GapLedger.Segment.MIXIN_CONFIGS, 1),
                Map.of());

        IllegalStateException thrown =
                assertThrows(IllegalStateException.class, () -> GapLedger.reconcile(ir, List.of(), surface));

        assertTrue(thrown.getMessage().contains("entrypoints"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("原件 2 条"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("承载 1 条"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("差 1 条"), thrown.getMessage());
    }

    @Test
    void dependencyMissingFromBothSidesThrows() {
        UmIr.Mod ir = mod(1, 1, 1);
        GapLedger.DeclarationSurface surface = surface(
                Map.of(
                        GapLedger.Segment.ENTRYPOINTS, 1,
                        GapLedger.Segment.DEPENDENCIES, 3,
                        GapLedger.Segment.MIXIN_CONFIGS, 1),
                Map.of());

        IllegalStateException thrown =
                assertThrows(IllegalStateException.class, () -> GapLedger.reconcile(ir, List.of(), surface));

        assertTrue(thrown.getMessage().contains("dependencies"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("差 2 条"), thrown.getMessage());
    }

    @Test
    void mixinConfigMissingFromBothSidesThrows() {
        UmIr.Mod ir = mod(1, 1, 1);
        GapLedger.DeclarationSurface surface = surface(
                Map.of(
                        GapLedger.Segment.ENTRYPOINTS, 1,
                        GapLedger.Segment.DEPENDENCIES, 1,
                        GapLedger.Segment.MIXIN_CONFIGS, 2),
                Map.of());

        IllegalStateException thrown =
                assertThrows(IllegalStateException.class, () -> GapLedger.reconcile(ir, List.of(), surface));

        assertTrue(thrown.getMessage().contains("mixins"), thrown.getMessage());
    }

    @Test
    void gapsAndIgnoredCountTowardTheRightSide() {
        UmIr.Mod ir = mod(1, 1, 1);
        // 原件 3 条 = 承载 1 条 + 缺口 1 条 + 留痕 1 条：三段各自配平，不该抛。
        GapLedger.DeclarationSurface surface = new GapLedger.DeclarationSurface(
                Map.of(
                        GapLedger.Segment.ENTRYPOINTS, 3,
                        GapLedger.Segment.DEPENDENCIES, 1,
                        GapLedger.Segment.MIXIN_CONFIGS, 1),
                Map.of(GapLedger.Segment.ENTRYPOINTS, 1),
                Map.of(GapLedger.Segment.ENTRYPOINTS, 1),
                Map.of());

        assertFalse(GapLedger.reconcile(ir, List.of(), surface).declarations() < 3);
    }

    @Test
    void unaccountableSegmentIsReportedInsteadOfChecked() {
        UmIr.Mod ir = mod(1, 1, 1);
        GapLedger.DeclarationSurface surface = new GapLedger.DeclarationSurface(
                Map.of(
                        GapLedger.Segment.ENTRYPOINTS, 1,
                        GapLedger.Segment.DEPENDENCIES, 99,
                        GapLedger.Segment.MIXIN_CONFIGS, 1),
                Map.of(),
                Map.of(),
                Map.of(GapLedger.Segment.DEPENDENCIES, "依赖原文与承载条数不是 1:1"));

        // 不可对账的段不参与等式（99 条不会触发抛），但必须留下可打印的一行——否则就是「装成对过账了」。
        GapLedger.reconcile(ir, List.of(), surface);

        List<String> lines = surface.unaccountableLines();
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).startsWith("reconcile-unavailable "), lines.get(0));
        assertTrue(lines.get(0).contains("段=dependencies"), lines.get(0));
        assertTrue(lines.get(0).contains("不可对账"), lines.get(0));
        assertTrue(lines.get(0).contains("1:1"), lines.get(0));
    }

    @Test
    void unavailableSurfaceMarksEverySegmentAndNeverPretendsToReconcile() {
        GapLedger.DeclarationSurface surface = GapLedger.DeclarationSurface.unavailable("便捷构造没带分母");

        GapLedger.reconcile(mod(1, 1, 1), List.of(), surface);

        assertEquals(3, surface.unaccountableLines().size(), surface.unaccountableLines().toString());
    }

    @Test
    void unaccountableNeedsAReasonAndCountsCannotBeNegative() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new GapLedger.DeclarationSurface(
                        Map.of(), Map.of(), Map.of(), Map.of(GapLedger.Segment.ENTRYPOINTS, " ")),
                "空原因等于既不核对也不解释");
        assertThrows(
                IllegalArgumentException.class,
                () -> GapLedger.DeclarationSurface.of(Map.of(GapLedger.Segment.ENTRYPOINTS, -1), Map.of()));
    }

    private static GapLedger.DeclarationSurface surface(
            Map<GapLedger.Segment, Integer> declared, Map<GapLedger.Segment, Integer> gaps) {
        return GapLedger.DeclarationSurface.of(declared, gaps);
    }

    /** 一份只有条数的 IR：入口点 / 依赖 / mixin 配置各若干条，内容与对账无关。 */
    private static UmIr.Mod mod(int entrypoints, int dependencies, int mixinConfigs) {
        List<UmIr.Entrypoint> entries = new java.util.ArrayList<>();
        for (int index = 0; index < entrypoints; index++) {
            entries.add(new UmIr.Entrypoint(
                    UmIr.Slot.INIT,
                    "example.Mod" + index,
                    "onInitialize",
                    "()V",
                    null,
                    "example/Mod" + index + ".class",
                    new UmIr.Origin("FABRIC", "fabric.mod.json", "/entrypoints/main/" + index)));
        }
        List<UmIr.Dependency> deps = new java.util.ArrayList<>();
        for (int index = 0; index < dependencies; index++) {
            deps.add(new UmIr.Dependency(
                    "dep" + index,
                    UmIr.DependencyKind.REQUIRED,
                    "1.0",
                    new UmIr.Origin("FABRIC", "fabric.mod.json", "/depends/dep" + index)));
        }
        List<UmIr.MixinConfig> configs = new java.util.ArrayList<>();
        for (int index = 0; index < mixinConfigs; index++) {
            configs.add(new UmIr.MixinConfig(
                    "example.mod" + index + ".mixins.json",
                    "example.mod" + index + ".mixins.json",
                    "example.mixin",
                    false,
                    List.of(),
                    List.of(),
                    new UmIr.Origin("FABRIC", "fabric.mod.json", "/mixins/" + index)));
        }
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact("example.jar", "0".repeat(64), 64L),
                new UmIr.Identity("examplemod", "1.0.0", "Example"),
                entries,
                configs,
                deps,
                List.of());
    }
}
