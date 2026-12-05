package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 跨格式依赖图与版本范围求值：满足就通过、缺失就拒、解析不了就说「我们不支持」并拒、冲突给最小冲突集。
 *
 * <p>每个用例只钉一条判据：范围语法正反例单独测，跨格式满足单独测，冲突见证单独测。
 */
class DependencyGraphTest {

    @Test
    void fabricModRequiringAForgeModIdIsSatisfied() {
        UmIr.Mod fabric = mod("fabricmod", "1.0.0", "FABRIC", required("forgeonly", ">=1.0 <2"));
        UmIr.Mod forge = mod("forgeonly", "1.4.2", "FORGE");

        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(List.of(fabric, forge));

        DependencyGraph.Verdict.Accepted accepted =
                assertInstanceOf(DependencyGraph.Verdict.Accepted.class, verdict, () -> "跨格式依赖必须解得开: " + verdict);
        assertEquals(1, accepted.edges().size());
        assertEquals("fabricmod", accepted.edges().get(0).fromModId());
        assertEquals("forgeonly", accepted.edges().get(0).toModId());
    }

    @Test
    void absentRequiredDependencyIsRefusedAsAModDefect() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("nowhere", ">=1.0"));

        // 输入换成清单完整的一侧：`loadedOnly` 里鞍带/垫片两档没参与判定，"从没出现"在那条路上不可判定
        // （那条断言由 DependencyTierVisibilityTest 钉住）。这条要验的是「清单完整时确实判 MISSING」。
        LoadRefusal refusal = singleRefusalOf(DependencyGraph.resolve(
                        List.of(mod),
                        new DependencySources(
                                DependencySources.loadedOnly(List.of(mod)).candidates(), Map.of(), true))
                .verdict());

        assertEquals(DependencyGraph.CODE_DEPENDENCY_MISSING, refusal.code());
        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "缺失依赖只有一方，不能造出两方见证");
        assertTrue(refusal.detail().contains("nowhere"), refusal.detail());
    }

    @Test
    void presentDependencyOutsideTheDeclaredRangeIsRefused() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("lib", ">=2.0 <3.0"));
        UmIr.Mod lib = mod("lib", "1.5.0", "FABRIC");

        LoadRefusal refusal = singleRefusal(List.of(mod, lib));

        assertEquals(DependencyGraph.CODE_DEPENDENCY_MISSING, refusal.code());
        assertTrue(refusal.detail().contains("1.5.0"), "拒绝理由必须写出实际版本: " + refusal.detail());
        assertTrue(refusal.detail().contains(">=2.0 <3.0"), "也必须写出声明范围: " + refusal.detail());
    }

    @Test
    void mavenRangeIsEvaluatedForForgeStyleDeclarations() {
        UmIr.Mod mod = mod("forgeish", "1.0.0", "FORGE", required("lib", "[1.0,2.0)"));
        assertEquals(
                0,
                refusals(List.of(mod, mod("lib", "1.9.9", "FORGE"))).size(),
                "Maven 左闭右开区间必须接受下界内的版本");
        assertEquals(
                1,
                refusals(List.of(mod, mod("lib", "2.0.0", "FORGE"))).size(),
                "右开的 Maven 区间必须拒绝上界自身");
    }

    @Test
    void exactMavenRangeAcceptsOnlyThatVersion() {
        UmIr.Mod mod = mod("pinned", "1.0.0", "NEOFORGE", required("lib", "[1.2.3]"));

        assertEquals(0, refusals(List.of(mod, mod("lib", "1.2.3", "NEOFORGE"))).size());
        assertEquals(1, refusals(List.of(mod, mod("lib", "1.2.4", "NEOFORGE"))).size());
    }

    @Test
    void unparseableRangeIsRefusedAsACapabilityGapInsteadOfBeingTreatedAsSatisfied() {
        // 预发布端点（-beta）现在可求值：这条范围解析得开、1.5.0 也确实落在里面，
        // 所以它不再是「我们看不懂」的样本——留着它就是拿一条已实现的能力钉一条失败期望。
        UmIr.Mod prerelease = mod("prerel", "1.0.0", "FABRIC", required("lib", ">=1.2.0-beta <2"));
        assertEquals(
                List.of(),
                refusals(List.of(prerelease, mod("lib", "1.5.0", "FABRIC"))),
                "预发布端点可求值之后，满足范围的制品必须放行");
        assertFalse(
                refusals(List.of(prerelease, mod("lib", "1.1.9", "FABRIC"))).isEmpty(),
                "可求值不等于恒真：低于下界的版本仍要拒");

        // 真正解析不了的写法才走能力缺口那一档。
        UmIr.Mod mod = mod("weird", "1.0.0", "FABRIC", required("lib", "1.2.beta"));
        UmIr.Mod lib = mod("lib", "1.5.0", "FABRIC");

        LoadRefusal refusal = singleRefusal(List.of(mod, lib));

        assertEquals(DependencyGraph.CODE_DEPENDENCY_RANGE_UNPARSEABLE, refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "我们解析不了就是我们的能力缺口");
        // 断言落在「这是我们的判断，不是版本不满足」这件事上，而不钉死某一句措辞：
        // detail 从「本加载器无法解析」改成了「本加载器不做猜测」，两句话说的是同一件事。
        assertTrue(
                refusal.detail().contains("不做猜测"),
                () -> "理由必须明说是我们不猜，而不是版本不满足: " + refusal.detail());
        assertFalse(
                refusal.detail().contains("不满足范围"),
                () -> "不许把我们看不懂写成版本不满足: " + refusal.detail());
    }

    @Test
    void conflictsRefuseBothSidesWithAMinimalWitness() {
        UmIr.Mod breaking = mod("breaker", "1.0.0", "FABRIC", breakOn("victim", "[1.0,2.0)"));
        UmIr.Mod victim = mod("victim", "1.5.0", "FORGE");

        DependencyGraph.Verdict.Refused refused = assertInstanceOf(
                DependencyGraph.Verdict.Refused.class, DependencyGraph.evaluate(List.of(breaking, victim)));

        LoadRefusal conflict = refused.refusals().stream()
                .filter(item -> item.code().equals(DependencyGraph.CODE_DEPENDENCY_CONFLICT))
                .findFirst()
                .orElseThrow(() -> new AssertionError("必须产出冲突记录: " + refused.refusals()));
        assertEquals(FailureKind.MOD_CONFLICT, conflict.kind());
        Attribution.ConflictWitness witness =
                assertInstanceOf(Attribution.ConflictWitness.class, conflict.attribution());
        assertEquals(List.of("breaker", "victim"), witness.minimalConflictSet());
        assertEquals(Map.of("breaker", true, "victim", true), witness.singletonVerdicts());
    }

    @Test
    void breaksAgainstAnAbsentModIsNotAConflict() {
        UmIr.Mod breaking = mod("breaker", "1.0.0", "FABRIC", breakOn("absent", "*"));

        assertEquals(List.of(), refusals(List.of(breaking)), "目标不在加载集合里就没有冲突可谈");
    }

    @Test
    void recommendsAndSuggestsAreIgnoredWhenUnsatisfied() {
        UmIr.Mod mod = mod(
                "polite",
                "1.0.0",
                "FABRIC",
                new UmIr.Dependency("softfriend", UmIr.DependencyKind.RECOMMENDS, "^1.0", ORIGIN),
                new UmIr.Dependency("maybe", UmIr.DependencyKind.SUGGESTS, "[1.0,)", ORIGIN));

        assertEquals(List.of(), refusals(List.of(mod)), "建议性依赖未满足不记台账、不拒绝");
    }

    @Test
    void semverShorthandsAreEvaluated() {
        assertTrue(VersionRange.matchesOrNull("~1.2", "1.2.7"), "~1.2 接受同小版本的补丁号");
        assertFalse(VersionRange.matchesOrNull("~1.2", "1.3.0"), "~1.2 不接受下一个次版本");
        assertTrue(VersionRange.matchesOrNull("^1.2", "1.9.0"), "^1.2 接受同主版本");
        assertFalse(VersionRange.matchesOrNull("^1.2", "2.0.0"), "^1.2 不接受下一个主版本");
        assertTrue(VersionRange.matchesOrNull("1.20.x", "1.20.1"), "x 通配按前缀匹配");
        assertFalse(VersionRange.matchesOrNull("1.20.x", "1.21.0"), "x 通配不跨前缀");
        assertTrue(VersionRange.matchesOrNull("*", "0.0.1"), "* 接受任何版本");
        assertEquals(null, VersionRange.matchesOrNull("1.2.beta", "1.2.0"), "非数字段必须是「不可解析」而不是 false");
    }

    @Test
    void edgesAreDeterministicRegardlessOfInputOrder() {
        // 单向依赖：aaa 依赖 zzz。两条判据（顺序无关 / 环依赖）不能共用一个夹具——
        // 互依赖本身就是环，用它验顺序无关会让「环被拒」这条判据悄悄改变这一条的结论。
        UmIr.Mod first = mod("aaa", "1.0.0", "FABRIC", required("zzz", ">=1.0"));
        UmIr.Mod second = mod("zzz", "1.0.0", "FABRIC");

        DependencyGraph.Verdict.Accepted one = assertInstanceOf(
                DependencyGraph.Verdict.Accepted.class, DependencyGraph.evaluate(List.of(first, second)));
        DependencyGraph.Verdict.Accepted other = assertInstanceOf(
                DependencyGraph.Verdict.Accepted.class, DependencyGraph.evaluate(List.of(second, first)));

        assertEquals(one.edges(), other.edges(), "边表必须与入参顺序无关");
        assertEquals(1, one.edges().size(), "单向依赖只有一条边: " + one.edges());
    }

    @Test
    void mutualRequiredDependenciesAreRefusedAsACycle() {
        // 环依赖一律拒：互依赖必须在装配前停下，并在 detail 里写出环上的 id 序列，
        // 否则玩家看到的是「加载卡住」而不是「这两个模组互相依赖」。
        UmIr.Mod first = mod("aaa", "1.0.0", "FABRIC", required("zzz", ">=1.0"));
        UmIr.Mod second = mod("zzz", "1.0.0", "FABRIC", required("aaa", ">=1.0"));

        LoadRefusal refusal = singleRefusal(List.of(first, second));

        assertEquals(DependencyGraph.CODE_DEPENDENCY_CYCLE, refusal.code());
        assertTrue(refusal.detail().contains("aaa"), "环上的 id 必须逐条写出: " + refusal.detail());
        assertTrue(refusal.detail().contains("zzz"), "环上的 id 必须逐条写出: " + refusal.detail());
    }

    // ------------------------------------------------------------------ 夹具

    private static final UmIr.Origin ORIGIN = new UmIr.Origin("FABRIC", "fabric.mod.json", "/depends/lib");

    /** 同一个夹具，输入换成判据已经给定的判决：断言与期望值不动，只换输入形状。 */
    private static LoadRefusal singleRefusalOf(DependencyGraph.Verdict verdict) {
        List<LoadRefusal> refusals = verdict instanceof DependencyGraph.Verdict.Refused refused
                ? refused.refusals()
                : List.of();
        assertEquals(1, refusals.size(), () -> "期望恰好一条拒绝: " + refusals);
        return refusals.get(0);
    }

    private static LoadRefusal singleRefusal(List<UmIr.Mod> mods) {
        List<LoadRefusal> refusals = refusals(mods);
        assertEquals(1, refusals.size(), () -> "期望恰好一条拒绝: " + refusals);
        return refusals.get(0);
    }

    private static List<LoadRefusal> refusals(List<UmIr.Mod> mods) {
        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(mods);
        if (verdict instanceof DependencyGraph.Verdict.Refused refused) {
            return refused.refusals();
        }
        return List.of();
    }

    private static UmIr.Dependency required(String modId, String range) {
        return new UmIr.Dependency(modId, UmIr.DependencyKind.REQUIRED, range, ORIGIN);
    }

    private static UmIr.Dependency breakOn(String modId, String range) {
        return new UmIr.Dependency(modId, UmIr.DependencyKind.BREAKS, range, ORIGIN);
    }

    private static UmIr.Mod mod(String modId, String version, String loader, UmIr.Dependency... dependencies) {
        return new UmIr.Mod(
                UmIr.VERSION,
                loader,
                UmIr.Side.BOTH,
                new UmIr.Artifact(modId + ".jar", "0".repeat(56) + String.format("%08x", modId.hashCode()), 128L),
                new UmIr.Identity(modId, version, null),
                List.of(),
                List.of(),
                List.of(dependencies),
                List.of());
    }
}
