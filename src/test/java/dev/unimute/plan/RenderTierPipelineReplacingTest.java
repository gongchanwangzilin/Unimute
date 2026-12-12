package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 「谁是替换渲染管线的单元」的判据必须两个方向都验：
 *
 * <p>① 自身 id 就是替换者（sodium / iris 的真实形态：它们在 {@code fabric.mod.json} 里不写 {@code provides}）；
 * ② 只声明 {@code provides} 含替换者的 id——这一档由原判据覆盖，证明新增的那条**没有把它废掉**。
 *
 * <p>只做 ① 是单向偏置：那会让「原来那条判据还活着吗」永远没人验。
 */
class RenderTierPipelineReplacingTest {

    private static final Set<String> REPLACING = Set.of("sodium", "iris");

    private static RenderTier.Subject subject(String unit, Set<String> provides, Set<String> targets) {
        return new RenderTier.Subject(unit, targets, false, provides, false, List.of());
    }

    @Test
    void selfIdIsEnoughEvenWhenProvidesIsEmpty() {
        RenderTier.Subject sodium = subject("sodium", Set.of(), Set.of("net/minecraft/client/Minecraft"));

        assertTrue(RenderTier.isRenderUnit(sodium, REPLACING),
                "sodium 自己不写 provides（实测 provides=None），靠自身 id 才算得上渲染单元");
    }

    @Test
    void declaredProvidesStillCounts() {
        RenderTier.Subject shim = subject("some-shim", Set.of("sodium"), Set.of("net/minecraft/client/Minecraft"));

        assertTrue(RenderTier.isRenderUnit(shim, REPLACING),
                "只声明 provides 的那一档必须继续成立——新增判据不许废掉原判据");
    }

    @Test
    void ordinaryModsAreStillNotRenderUnits() {
        RenderTier.Subject ordinary = subject("create", Set.of("flywheel"),
                Set.of("net/minecraft/world/level/Level"));

        assertFalse(RenderTier.isRenderUnit(ordinary, REPLACING),
                "既不是替换者、也不在渲染包里的单元不许被算成渲染单元");
    }

    @Test
    void replacingUnitGetsRiskRowsEvenWithoutRenderTargets() {
        List<RenderTier.Verdict> verdicts = RenderTier.classify(List.of(subject("iris", Set.of(),
                Set.of("net/minecraft/client/Minecraft"))), REPLACING);

        assertTrue(verdicts.get(0).renderTarget(), "iris 是替换者，必须是渲染单元");
        assertFalse(verdicts.get(0).risks().isEmpty(), "渲染单元要出三查风险行");
    }
}
