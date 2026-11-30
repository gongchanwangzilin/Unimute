package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.LoadRefusal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 仲裁引擎：四种判据各自的三种结局（出选择 / 只提示 / 一个结论都不出）。
 *
 * <p>每条判据都同时带正向用例与负向用例——{@code CRITICAL} 与 {@code WARNING} 两档并存时，
 * 只测一档就等于把判据写成了常量。
 */
class ArbitratorTest {

    // ------------------------------------------------------------------ 构造工具

    private static ArbitrationArtifact artifact(String name, String modId, List<String> requires, List<ArbitrationArtifact.Break> breaks) {
        return new ArbitrationArtifact(
                name,
                DependencyClosureTest.sha(name),
                false,
                Optional.empty(),
                List.of(new ArbitrationArtifact.Member(modId, "1.0.0", requires, breaks)));
    }

    private static ArbitrationArtifact simple(String name, String modId) {
        return artifact(name, modId, List.of(), List.of());
    }

    private static CompatFamilies.Rule family(
            String name, CompatFamilies.Kind kind, List<String> members) {
        boolean exclusive = kind == CompatFamilies.Kind.CONFLICT;
        return new CompatFamilies.Rule(
                name,
                kind,
                name,
                exclusive,
                exclusive ? CompatFamilies.Severity.CRITICAL : CompatFamilies.Severity.WARNING,
                members,
                "why",
                List.of(),
                List.of());
    }

    private static CompatFamilies.Rules rules(CompatFamilies.Rule... families) {
        return new CompatFamilies.Rules(
                List.of(families), new CompatFamilies.GlobalImpact(2, CompatFamilies.Severity.CRITICAL), "fp0", List.of());
    }

    private static Arbitrator.Result evaluate(
            List<ArbitrationArtifact> artifacts,
            CompatFamilies.Rules rules,
            Map<String, InjectionSurface.Surface> surfaces,
            List<LoadRefusal> refusals) {
        return Arbitrator.evaluate(new Arbitrator.Case(
                artifacts,
                rules,
                surfaces,
                InjectionSurface.Scope.none(),
                DomainLedger.Ledger.absent("contracts/domain-ledgers.json"),
                refusals));
    }

    // ------------------------------------------------------------------ 家族互斥

    @Test
    void exclusiveFamilyBlocksUntilChosenAndListsEachSide() {
        List<ArbitrationArtifact> artifacts = List.of(
                simple("sodium.jar", "sodium"),
                simple("embeddium.jar", "embeddium"),
                artifact("xplat.jar", "architectury", List.of("embeddium"), List.of()));

        Arbitrator.Result result = evaluate(
                artifacts,
                rules(family("render-backend", CompatFamilies.Kind.CONFLICT, List.of("sodium", "embeddium"))),
                Map.of(),
                List.of());

        ArbitrationFinding finding = result.findings().get(0);
        assertEquals(ArbitrationFinding.Kind.FAMILY_EXCLUSIVE, finding.kind());
        assertEquals(ArbitrationFinding.Options.CHOOSE_ONE, finding.options());
        assertTrue(result.blocking(), "互斥族必须拦住启动，直到玩家选一个");
        assertEquals(List.of("a", "b"), finding.sideIds());

        ArbitrationFinding.Side embeddium = finding.sides().stream()
                .filter(side -> side.label().equals("embeddium"))
                .findFirst()
                .orElseThrow();
        assertEquals("embeddium", embeddium.label());
        assertEquals(List.of("embeddium.jar"), embeddium.artifacts());
        assertEquals(List.of("architectury"), embeddium.closure().levels().get(1));

        String sodiumSide = finding.sides().stream()
                .filter(side -> side.label().equals("sodium"))
                .findFirst()
                .orElseThrow()
                .id();
        assertEquals(List.of("embeddium.jar", "xplat.jar"), finding.disabledIfKeeping(sodiumSide),
                "留 sodium 时，embeddium 与依赖它的 architectury 一起走");
        assertEquals(List.of("embeddium.jar", "sodium.jar", "xplat.jar"), finding.disabledIfKeepingNone());
    }

    @Test
    void coexistHintOnlyWarns() {
        List<ArbitrationArtifact> artifacts = List.of(simple("jei.jar", "jei"), simple("rei.jar", "roughlyenoughitems"));

        Arbitrator.Result result = evaluate(
                artifacts,
                rules(family("recipe-viewer", CompatFamilies.Kind.COEXIST_HINT, List.of("jei", "roughlyenoughitems"))),
                Map.of(),
                List.of());

        ArbitrationFinding finding = result.findings().get(0);
        assertEquals(ArbitrationFinding.Kind.FAMILY_WARNING, finding.kind());
        assertEquals(ArbitrationFinding.Options.WARN_ONLY, finding.options());
        assertFalse(result.blocking(), "可共存的族不许拦启动");
        assertFalse(finding.disabledIfKeeping("a").isEmpty(), "即使不拦，也要能算出「如果选它会移走什么」");
    }

    @Test
    void dependencyKindProducesNoConflictFinding() {
        List<ArbitrationArtifact> artifacts = List.of(simple("iris.jar", "iris"), simple("sodium.jar", "sodium"));

        Arbitrator.Result result = evaluate(
                artifacts,
                rules(family("shader-backend-pairing", CompatFamilies.Kind.DEPENDENCY, List.of("iris", "sodium"))),
                Map.of(),
                List.of());

        assertTrue(result.findings().isEmpty(), "dependency 族一个冲突结论都不许出");
        assertTrue(result.observations().stream().anyMatch(row -> row.contains("family-kind=dependency")),
                "不出结论也要留一行，否则报表上看起来「这一族判完了」：" + result.observations());
    }

    // ------------------------------------------------------------------ 全局影响

    @Test
    void globalImpactFiresOverThresholdAndSkipsVendoredLibraries() {
        List<ArbitrationArtifact> artifacts = List.of(
                simple("sodium.jar", "sodium"),
                simple("a.jar", "alpha"),
                simple("b.jar", "beta"),
                simple("c.jar", "gamma"));
        String shared = "net/minecraft/class_761#method_3252(Lnet/minecraft/class_4184;)V";
        String vendored = "org/spongepowered/asm/mixin/Mixin#apply()V";
        Map<String, InjectionSurface.Surface> surfaces = new LinkedHashMap<>();
        surfaces.put("sodium.jar", new InjectionSurface.Surface(
                "sodium.jar",
                List.of("sodium"),
                List.of(new InjectionSurface.Ref(shared, InjectionSurface.RewriteKind.OVERWRITE, "OVERWRITE"),
                        new InjectionSurface.Ref(vendored, InjectionSurface.RewriteKind.OVERWRITE, "OVERWRITE")),
                List.of(),
                false));
        for (String other : List.of("a.jar", "b.jar", "c.jar")) {
            surfaces.put(other, new InjectionSurface.Surface(
                    other,
                    List.of(other.replace(".jar", "")),
                    List.of(new InjectionSurface.Ref(shared, InjectionSurface.RewriteKind.INJECT, "INJECT")),
                    List.of(),
                    false));
        }

        Arbitrator.Result result = evaluate(artifacts, rules(), surfaces, List.of());

        ArbitrationFinding finding = result.findings().stream()
                .filter(candidate -> candidate.kind() == ArbitrationFinding.Kind.GLOBAL_IMPACT)
                .filter(candidate -> candidate.subject().equals("sodium.jar"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("三件共享同一处改写，必须出 GLOBAL_IMPACT：" + result.findings()));
        assertEquals(ArbitrationFinding.Options.KEEP_IT_OR_GAMEPLAY, finding.options());
        assertEquals(2, finding.sides().size(), "只有两个选项：留它 / 留玩法");
        assertEquals(List.of("a.jar", "b.jar", "c.jar"), finding.sides().get(1).artifacts());
        assertEquals(List.of("sodium.jar"), finding.disabledIfKeeping("gameplay"),
                "留玩法 = 把它移出去");
        assertEquals(List.of("a.jar", "b.jar", "c.jar"), finding.disabledIfKeeping("it"),
                "留它 = 把被波及的三件移出去");
    }

    @Test
    void globalImpactBelowThresholdIsSilent() {
        List<ArbitrationArtifact> artifacts = List.of(simple("sodium.jar", "sodium"), simple("a.jar", "alpha"));
        String shared = "net/minecraft/class_761#method_3252()V";
        Map<String, InjectionSurface.Surface> surfaces = new LinkedHashMap<>();
        surfaces.put("sodium.jar", new InjectionSurface.Surface(
                "sodium.jar", List.of("sodium"),
                List.of(new InjectionSurface.Ref(shared, InjectionSurface.RewriteKind.OVERWRITE, "OVERWRITE")),
                List.of(), false));
        surfaces.put("a.jar", new InjectionSurface.Surface(
                "a.jar", List.of("alpha"),
                List.of(new InjectionSurface.Ref(shared, InjectionSurface.RewriteKind.INJECT, "INJECT")),
                List.of(), false));

        Arbitrator.Result result = evaluate(artifacts, rules(), surfaces, List.of());

        assertTrue(result.findings().stream()
                        .noneMatch(finding -> finding.kind() == ArbitrationFinding.Kind.GLOBAL_IMPACT),
                "阈值 2 只波及 1 件，不该出结论");
    }

    // ------------------------------------------------------------------ 同一 modId 两份文件

    @Test
    void sameModIdFromTwoJarsIsConflict() {
        List<ArbitrationArtifact> artifacts = List.of(
                simple("sodium-fabric.jar", "sodium"), simple("sodium-forge.jar", "sodium"));

        Arbitrator.Result result = evaluate(artifacts, rules(), Map.of(), List.of());

        ArbitrationFinding finding = result.findings().get(0);
        assertEquals(ArbitrationFinding.Kind.MOD_ID_DUPLICATE, finding.kind());
        assertEquals(2, finding.sides().size());
        assertTrue(result.blocking());
    }

    @Test
    void twoMemberIdsOfOneJarAreOneSide() {
        ArbitrationArtifact multi = new ArbitrationArtifact(
                "embeddium.jar",
                DependencyClosureTest.sha("embeddium.jar"),
                false,
                Optional.empty(),
                List.of(new ArbitrationArtifact.Member("embeddium", "0.3.31", List.of(), List.of()),
                        new ArbitrationArtifact.Member("rubidium", "0.3.31", List.of(), List.of())));
        List<ArbitrationArtifact> artifacts = List.of(simple("sodium.jar", "sodium"), multi);

        Arbitrator.Result result = evaluate(
                artifacts,
                rules(family("render-backend", CompatFamilies.Kind.CONFLICT, List.of("sodium", "embeddium", "rubidium"))),
                Map.of(),
                List.of());

        ArbitrationFinding finding = result.findings().get(0);
        assertEquals(2, finding.sides().size(),
                "一个 jar 声明两个成员只算一侧：按 modId 分会给玩家一个做不到的选项");
        assertEquals(List.of("embeddium+rubidium"),
                finding.sides().stream().map(ArbitrationFinding.Side::label).filter(label -> label.contains("+")).toList());
    }

    @Test
    void oneJarDeclaringTwoModsIsNotADuplicate() {
        ArbitrationArtifact multi = new ArbitrationArtifact(
                "embeddium.jar",
                DependencyClosureTest.sha("embeddium.jar"),
                false,
                Optional.empty(),
                List.of(new ArbitrationArtifact.Member("embeddium", "0.3.31", List.of(), List.of()),
                        new ArbitrationArtifact.Member("rubidium", "0.3.31", List.of(), List.of())));

        Arbitrator.Result result = evaluate(List.of(multi), rules(), Map.of(), List.of());

        assertTrue(result.findings().isEmpty(), "一个 jar 声明两个 mod 是合法形态（用户 2026-11-30 裁定）");
    }

    // ------------------------------------------------------------------ breaks 声明

    @Test
    void declaredBreaksIsAChoiceWithAuthorEvidence() {
        List<ArbitrationArtifact> artifacts = List.of(
                artifact("sodium.jar", "sodium", List.of(),
                        List.of(new ArbitrationArtifact.Break("optifabric", ""))),
                simple("optifabric.jar", "optifabric"));

        Arbitrator.Result result = evaluate(artifacts, rules(), Map.of(), List.of());

        ArbitrationFinding finding = result.findings().get(0);
        assertEquals(ArbitrationFinding.Kind.BREAKS_DECLARED, finding.kind());
        assertEquals(ArbitrationFinding.Options.CHOOSE_ONE, finding.options());
        assertTrue(finding.evidence().stream().anyMatch(row -> row.startsWith("declares_breaks=optifabric")),
                "证据必须是制品自己那句话：" + finding.evidence());
        assertTrue(finding.evidence().stream().anyMatch(row -> row.startsWith("version-condition-unchecked")),
                "版本条件没求值就要说出来：" + finding.evidence());
    }

    // ------------------------------------------------------------------ 依赖问题

    @Test
    void dependencyRefusalBecomesBlockedWithoutFakeChoice() {
        LoadRefusal refusal = new LoadRefusal(
                "DEPENDENCY_MISSING",
                "solmaid -> touhou_little_maid",
                "CLS-006",
                "模组 solmaid 声明必需依赖 touhou_little_maid，但本次加载集合里没有它",
                new Attribution.SingleModArtifact("solmaid", "REQUIRED", List.of("dependencies#touhou")),
                false);
        List<ArbitrationArtifact> artifacts = List.of(simple("solmaid.jar", "solmaid"));

        Arbitrator.Result result = evaluate(artifacts, rules(), Map.of(), List.of(refusal));

        ArbitrationFinding finding = result.findings().get(0);
        assertEquals(ArbitrationFinding.Kind.DEPENDENCY_PROBLEM, finding.kind());
        assertEquals(ArbitrationFinding.Options.BLOCKED, finding.options(),
                "缺依赖没有可选项，不许显示一个假的二选一");
        assertTrue(result.blocking());
        assertThrows(IllegalArgumentException.class, () -> finding.disabledIfKeeping("nope"),
                "不存在的侧必须当场抛，不许静默当成「不移任何东西」");
        assertEquals("", finding.fingerprint(), "没有选择就不该有可持久化的指纹");
    }

    // ------------------------------------------------------------------ 缺数据时不许静默

    @Test
    void absentLedgerAndSurfacesAreRecordedNotGuessed() {
        Arbitrator.Result result = evaluate(List.of(simple("sodium.jar", "sodium")), rules(), Map.of(), List.of());

        assertTrue(result.observations().stream().anyMatch(row -> row.contains("domain-ledger-absent")),
                "没有领域账本就是「这一路没判」，必须留一行：" + result.observations());
        assertTrue(result.observations().stream().anyMatch(row -> row.startsWith("global-impact-unchecked")),
                "没有注入面就是「GLOBAL_IMPACT 没判」，必须留一行：" + result.observations());
    }

    // ------------------------------------------------------------------ 指纹稳定

    @Test
    void fingerprintsAreStableAndSideSensitive() {
        List<ArbitrationArtifact> artifacts = List.of(
                simple("sodium.jar", "sodium"), simple("embeddium.jar", "embeddium"));
        CompatFamilies.Rules rules = rules(family("render-backend", CompatFamilies.Kind.CONFLICT, List.of("sodium", "embeddium")));

        String first = evaluate(artifacts, rules, Map.of(), List.of()).findings().get(0).fingerprint();
        String second = evaluate(artifacts, rules, Map.of(), List.of()).findings().get(0).fingerprint();
        assertEquals(first, second, "同一输入两次必须给同一指纹，否则自动应用失效");

        CompatFamilies.Rules otherRules = new CompatFamilies.Rules(
                rules.families(), rules.globalImpact(), "fp1", List.of());
        String withOtherRules = evaluate(artifacts, otherRules, Map.of(), List.of()).findings().get(0).fingerprint();
        assertFalse(first.equals(withOtherRules), "规则集变了指纹必须变，玩家要重新选");
    }

    @Test
    void reportLinesCarryCountsAndObservations() {
        List<ArbitrationArtifact> artifacts = List.of(
                simple("sodium.jar", "sodium"), simple("embeddium.jar", "embeddium"));
        Arbitrator.Result result = evaluate(
                artifacts,
                rules(family("render-backend", CompatFamilies.Kind.CONFLICT, List.of("sodium", "embeddium"))),
                Map.of(),
                List.of());

        List<String> lines = ArbitrationSummary.reportLines(result);
        assertEquals("arbitration blocking=1 warning=0 findings=1", lines.get(0));
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("  evidence member=sodium")),
                "证据行要逐条给出：" + lines);
        assertTrue(lines.stream().anyMatch(line -> line.startsWith("observation ")),
                "观测行也要进报告：" + lines);
        assertEquals(Map.of("FAMILY_EXCLUSIVE", 1), Arbitrator.countByKind(result));
        Set<String> identities = Arbitrator.identities(new Arbitrator.Case(
                artifacts,
                rules(),
                Map.of(),
                InjectionSurface.Scope.none(),
                DomainLedger.Ledger.absent("x"),
                new ArrayList<>()));
        assertTrue(identities.stream().allMatch(identity -> identity.contains("@1.0.0#")), identities.toString());
    }
}
