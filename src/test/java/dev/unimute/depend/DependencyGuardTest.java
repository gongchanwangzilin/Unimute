package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 依赖判定的三条硬规矩（用户 2026-11-29 追认）：自依赖/环依赖、{@code provides} 冒充、以及
 * 「读不懂范围就说读不懂」。
 *
 * <p>共同点：这三种形态都不是「我们没实现」，也不是可以软化处理的兼容问题——放行会让加载结果
 * 不确定，或者让两套同名内容同时注册，所以一律显式拒绝并写出是哪几个 id。
 */
class DependencyGuardTest {

    @Test
    void selfDependencyIsRefusedWithTheIdSequence() {
        UmIr.Mod mod = mod("selfish", "1.0.0", dep("selfish", UmIr.DependencyKind.REQUIRED, "[1.0.0,)"));

        LoadRefusal refusal = firstRefusal(DependencyGraph.evaluate(List.of(mod)));

        assertEquals(DependencyGraph.CODE_DEPENDENCY_CYCLE, refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertTrue(refusal.detail().contains("自依赖"), refusal.detail());
        assertTrue(refusal.detail().contains("[selfish, selfish]"), refusal.detail());
    }

    @Test
    void twoModCycleIsRefusedWithTheWholeCycle() {
        UmIr.Mod left = mod("alpha", "1.0.0", dep("beta", UmIr.DependencyKind.REQUIRED, "[1.0.0,)"));
        UmIr.Mod right = mod("beta", "1.0.0", dep("alpha", UmIr.DependencyKind.REQUIRED, "[1.0.0,)"));

        LoadRefusal refusal = firstRefusal(DependencyGraph.evaluate(List.of(left, right)));

        assertEquals(DependencyGraph.CODE_DEPENDENCY_CYCLE, refusal.code());
        assertTrue(refusal.detail().contains("alpha"), refusal.detail());
        assertTrue(refusal.detail().contains("beta"), refusal.detail());
        assertTrue(refusal.detail().contains("→"), refusal.detail());
    }

    @Test
    void providesThatShadowsAnotherModsRealIdIsRefused() {
        UmIr.Mod owner = mod("realmod", "2.0.0");
        UmIr.Mod faker = mod("faker", "1.0.0");

        LoadRefusal refusal = firstRefusal(
                DependencyGraph.evaluate(List.of(owner, faker), DependencyGraph.platformProvidedIds(),
                        Map.of("realmod", "faker")));

        assertEquals(DependencyGraph.CODE_PROVIDES_IMPERSONATES, refusal.code());
        assertTrue(refusal.detail().contains("faker"), refusal.detail());
        assertTrue(refusal.detail().contains("realmod"), refusal.detail());
    }

    @Test
    void providesForAnIdNobodyElseOwnsIsRecordedAsTheProvider() {
        UmIr.Mod provider = mod("provider", "1.0.0");

        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(
                List.of(provider), DependencyGraph.platformProvidedIds(), Map.of("api-shim", "provider"));

        DependencyGraph.Verdict.Accepted accepted =
                assertInstanceOf(DependencyGraph.Verdict.Accepted.class, verdict);
        assertEquals("provider", accepted.providedBy().get("api-shim"));
    }

    @Test
    void rangeWeCannotParseSaysSoInsteadOfCountingAsSatisfied() {
        UmIr.Mod dependent = mod("dependent", "1.0.0", dep("target", UmIr.DependencyKind.REQUIRED, "@1.0.5"));
        UmIr.Mod target = mod("target", "1.0.5");

        LoadRefusal refusal = firstRefusal(DependencyGraph.evaluate(List.of(dependent, target)));

        assertEquals(DependencyGraph.CODE_DEPENDENCY_RANGE_UNPARSEABLE, refusal.code());
        assertTrue(refusal.detail().contains("无法判断") || refusal.detail().contains("无法解析"), refusal.detail());
        assertTrue(refusal.detail().contains("@1.0.5"), refusal.detail());
    }

    private static LoadRefusal firstRefusal(DependencyGraph.Verdict verdict) {
        DependencyGraph.Verdict.Refused refused =
                assertInstanceOf(DependencyGraph.Verdict.Refused.class, verdict);
        assertEquals(1, refused.refusals().size(), () -> "只该有一条拒绝: " + refused.refusals());
        return refused.refusals().get(0);
    }

    private static UmIr.Dependency dep(String modId, UmIr.DependencyKind kind, String range) {
        return new UmIr.Dependency(
                modId, kind, range, new UmIr.Origin("fabric", "fabric.mod.json", "/depends/" + modId));
    }

    private static UmIr.Mod mod(String id, String version, UmIr.Dependency... dependencies) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "fabric",
                UmIr.Side.BOTH,
                new UmIr.Artifact(id + ".jar", "0".repeat(64), 1L),
                new UmIr.Identity(id, version, id, List.of(), List.of()),
                List.of(),
                List.of(),
                List.of(dependencies),
                List.of());
    }
}
