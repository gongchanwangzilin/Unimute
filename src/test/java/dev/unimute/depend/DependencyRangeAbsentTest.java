package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.ir.UmIr;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 「没写版本范围」与「范围语法坏了」是两个事实，出口必须不同。
 *
 * <p>上游语义：{@code [[dependencies.x]]} 里没有 {@code versionRange} 键（Fabric 侧没有
 * {@code depends.x} 的版本串）就是「不限定版本」。真语料里有这种形态——
 * {@code continuity-3.0.0+1.20.1.forge.jar} 的两条 {@code mandatory=true} 依赖都没有这个键。
 * 我们一度把 {@code null} 一路喂给 {@code VersionRange.evaluate}，于是一个正常制品被判「范围解析不了」，
 * 证据行还去怪版本的限定符——性质从「我们的债」翻成「模组写错」，这是最贵的一类归因错误。
 *
 * <p>本用例的唯一变量是「键写没写」：写了且能解析、没写、写了但语法坏，三种结局各自一条，
 * 外加 {@code BREAKS} 走同一条判据（没写范围 ⇒ 任何版本都命中）。
 */
class DependencyRangeAbsentTest {

    @Test
    void absentVersionRangeMeansNoConstraintAndTheDependencyIsSatisfied() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("lib", null));
        UmIr.Mod lib = mod("lib", "3.7.1", "FABRIC");

        DependencyGraph.Outcome outcome =
                DependencyGraph.resolve(List.of(mod, lib), DependencySources.loadedOnly(List.of(mod, lib)));

        assertInstanceOf(
                DependencyGraph.Verdict.Accepted.class,
                outcome.verdict(),
                () -> "没写范围是「不限定版本」，不是「解析不了」: " + outcome.verdict());
        String basis = outcome.resolutions().get(0).basis();
        assertTrue(
                basis.contains("制品未声明版本范围"),
                "证据行要写出这个依赖没有范围，实际是: " + basis);
        assertFalse(basis.contains("null"), "证据行不许把缺失的键印成 \"null\"，实际是: " + basis);
    }

    @Test
    void blankVersionRangeIsTreatedTheSameAsAnAbsentKey() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("lib", "   "));

        DependencyGraph.Verdict verdict =
                DependencyGraph.evaluate(List.of(mod, mod("lib", "1.0.0", "FABRIC")));

        assertInstanceOf(
                DependencyGraph.Verdict.Accepted.class, verdict, () -> "空白范围与键不存在同义: " + verdict);
    }

    @Test
    void absentRangeOnAMissingDependencyStillRefusesWithoutClaimingARange() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("nowhere", null));

        // 同 DependencyGraphTest：换成清单完整的一侧，让「确实没装」在那个输入形状下可判定。
        LoadRefusal refusal = singleRefusalOf(DependencyGraph.resolve(
                        List.of(mod),
                        new DependencySources(
                                DependencySources.loadedOnly(List.of(mod)).candidates(), Map.of(), true))
                .verdict());

        assertEquals(DependencyGraph.CODE_DEPENDENCY_MISSING, refusal.code(), "依赖确实没装，仍是缺失");
        assertTrue(
                refusal.detail().contains("未声明（不限定版本）"),
                "证据行要写清这条声明没有范围，实际是: " + refusal.detail());
        assertFalse(
                refusal.detail().contains("\"null\""), "证据行不许出现 \"null\"，实际是: " + refusal.detail());
    }

    @Test
    void syntacticallyBrokenRangeIsStillOurDebtWithTheRawTextQuoted() {
        UmIr.Mod mod = mod("needy", "1.0.0", "FABRIC", required("lib", "[1.0"));

        LoadRefusal refusal = singleRefusal(List.of(mod, mod("lib", "1.0.0", "FABRIC")));

        assertEquals(
                DependencyGraph.CODE_DEPENDENCY_RANGE_UNPARSEABLE,
                refusal.code(),
                "写了但解析不了才是「我们看不懂」");
        assertTrue(refusal.detail().contains("[1.0"), "必须把原文贴出来: " + refusal.detail());
    }

    @Test
    void absentRangeOnABreaksDeclarationMatchesAnyVersion() {
        UmIr.Mod mod = mod("strict", "1.0.0", "FABRIC", breakOn("other", null));

        LoadRefusal refusal = singleRefusal(List.of(mod, mod("other", "1.0.0", "FABRIC")));

        assertEquals(
                DependencyGraph.CODE_DEPENDENCY_CONFLICT,
                refusal.code(),
                "没写范围的 BREAKS 是「任何版本都不共存」，不是「判不了」");
        assertTrue(refusal.detail().contains("未声明（不限定版本）"), refusal.detail());
    }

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

    private static final UmIr.Origin ORIGIN = new UmIr.Origin("FABRIC", "needy.jar!/fabric.mod.json#/depends", "/depends/needy");
}
