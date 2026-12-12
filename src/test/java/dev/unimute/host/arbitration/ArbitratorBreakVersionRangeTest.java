package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadRefusal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * {@code breaks} 声明里的版本条件必须真求值：判得了就按判据走，判不了就写明判不了。
 *
 * <p>真实形态：{@code sodium-fabric-0.5.13} 声明 {@code breaks: iris "<1.7.6"}，而同一批里的 iris 正是
 * {@code 1.7.6}——不求值就把「两件正常一起装」判成冲突并拒绝（{@code UI_LAUNCH_CHOICE_UNAVAILABLE}）。
 * 那是**误杀方向**，比漏判贵得多，所以这几条同时钉住两个方向：
 *
 * <ul>
 *   <li>区间**不覆盖**在场版本 → 不出冲突结论，并在 observations 里留下区间与在场版本（可复核）；</li>
 *   <li>区间**覆盖**在场版本 → 仍然阻断（不许为了修误杀把真冲突一起放掉）。</li>
 * </ul>
 *
 * <p>求值器只有 {@code depend/VersionRange} 一份，这里的四组用例正好钉住它被真接上：半开区间、
 * 精确匹配、段数值比较（{@code 1.7.10} 与 {@code 1.7.9} 按数值比而非字典序）、以及「限定符判不了」那一档。
 */
class ArbitratorBreakVersionRangeTest {

    /** 反例①：{@code range=<1.7.6} 对在场 {@code iris 1.7.6} 不成立——不许判成冲突。 */
    @Test
    void aHalfOpenRangeThatDoesNotCoverThePresentVersionIsNotAConflict() {
        Arbitrator.Result result = evaluate("<1.7.6", "1.7.6");

        assertTrue(findings(result, ArbitrationFinding.Kind.BREAKS_DECLARED).isEmpty(),
                "iris 1.7.6 不在 <1.7.6 里，声明不成立，不许阻断: " + result.findings());
        assertFalse(result.blocking(), "不成立的声明不该拦住启动");
        assertTrue(result.observations().stream().anyMatch(line -> line.startsWith("breaks-version-condition-false")
                        && line.contains("range=<1.7.6") && line.contains("iris@1.7.6")),
                "不出结论也要留一行，写明区间与在场版本（可复核）: " + result.observations());
    }

    /** 反例②的正对着：{@code range=<1.7.7} 对在场 {@code iris 1.7.6} 成立——必须仍然阻断。 */
    @Test
    void aHalfOpenRangeThatCoversThePresentVersionStillBlocks() {
        Arbitrator.Result result = evaluate("<1.7.7", "1.7.6");

        ArbitrationFinding finding = findings(result, ArbitrationFinding.Kind.BREAKS_DECLARED).get(0);
        assertTrue(result.blocking(), "区间覆盖在场版本时，作者的声明必须照旧成立");
        assertTrue(finding.evidence().stream().anyMatch(row -> row.startsWith("version-condition=matches")
                        && row.contains("range=<1.7.7") && row.contains("iris@1.7.6")),
                "证据要写出求值结论（成立）与在场的版本: " + finding.evidence());
    }

    /** Maven 精确区间：{@code [1.7.6]} 只对恰好 1.7.6 成立，对 1.7.7 不成立。 */
    @Test
    void anExactMavenIntervalAppliesOnlyToThatExactVersion() {
        Arbitrator.Result matches = evaluate("[1.7.6]", "1.7.6");
        Arbitrator.Result refuted = evaluate("[1.7.6]", "1.7.7");

        assertEquals(1, findings(matches, ArbitrationFinding.Kind.BREAKS_DECLARED).size(),
                "精确区间命中时必须阻断: " + matches.findings());
        assertTrue(findings(refuted, ArbitrationFinding.Kind.BREAKS_DECLARED).isEmpty(),
                "精确区间只认那一个版本，1.7.7 不成立: " + refuted.findings());
    }

    /** 段数值比较：{@code <1.7.10} 覆盖 {@code 1.7.9}，{@code <1.7.9} 不覆盖 {@code 1.7.10}。字典序会把两条都判反。 */
    @Test
    void patchNumbersCompareAsNumbersNotAsText() {
        Arbitrator.Result lowerBoundApplies = evaluate("<1.7.10", "1.7.9");
        Arbitrator.Result higherBoundRefuted = evaluate("<1.7.9", "1.7.10");

        assertEquals(1, findings(lowerBoundApplies, ArbitrationFinding.Kind.BREAKS_DECLARED).size(),
                "1.7.9 < 1.7.10（按段数值比），声明成立: " + lowerBoundApplies.findings());
        assertTrue(findings(higherBoundRefuted, ArbitrationFinding.Kind.BREAKS_DECLARED).isEmpty(),
                "1.7.10 不小于 1.7.9（按段数值比），声明不成立: " + higherBoundRefuted.findings());
    }

    /** 判不了的那一档：版本限定符排不出先后 → 保留结论，但证据必须写「这是没判」，不许写成成立。 */
    @Test
    void anUndecidableVersionQualifierKeepsTheFindingButSaysSo() {
        Arbitrator.Result result = evaluate("<1.7.6", "1.7.6-vegas");

        ArbitrationFinding finding = findings(result, ArbitrationFinding.Kind.BREAKS_DECLARED).get(0);
        assertTrue(finding.evidence().stream().anyMatch(row -> row.startsWith("version-condition-unchecked")
                        && row.contains("reason=") && row.contains("iris@1.7.6-vegas")),
                "判不了就说不判，并写明是哪一种判不了: " + finding.evidence());
        assertTrue(finding.evidence().stream().noneMatch(row -> row.contains("version-condition=matches")),
                "判不了不许写成成立: " + finding.evidence());
    }

    /** 作者没写版本条件：声明对任何版本都成立（这一档本来就成立，别被求值器顺手放掉）。 */
    @Test
    void aBreakWithoutARangeStillApplies() {
        Arbitrator.Result result = evaluate("", "1.7.6");

        ArbitrationFinding finding = findings(result, ArbitrationFinding.Kind.BREAKS_DECLARED).get(0);
        assertTrue(finding.evidence().stream().anyMatch(row ->
                        row.equals("version-condition-unchecked range=none：作者没写版本条件，这条声明对任何版本都成立")),
                "没有版本条件时结论照旧成立，并说清「为何不涉及求值」: " + finding.evidence());
        assertTrue(result.blocking());
    }

    private static List<ArbitrationFinding> findings(Arbitrator.Result result, ArbitrationFinding.Kind kind) {
        return result.findings().stream().filter(finding -> finding.kind() == kind).toList();
    }

    /** sodium 声明 {@code breaks: iris <range>}，iris 以 {@code version} 在场——判据只差这两样。 */
    private static Arbitrator.Result evaluate(String range, String irisVersion) {
        List<ArbitrationArtifact> artifacts = List.of(
                artifact("sodium-fabric-0.5.13.jar", "sodium", "0.5.13",
                        List.of(new ArbitrationArtifact.Break("iris", range))),
                artifact("iris-1.7.6.jar", "iris", irisVersion, List.of()));
        return Arbitrator.evaluate(new Arbitrator.Case(
                artifacts,
                new CompatFamilies.Rules(
                        List.of(),
                        new CompatFamilies.GlobalImpact(2, CompatFamilies.Severity.CRITICAL),
                        "fp0",
                        List.of()),
                Map.of(),
                InjectionSurface.Scope.none(),
                DomainLedger.Ledger.absent("contracts/domain-ledgers.json"),
                List.<LoadRefusal>of()));
    }

    private static ArbitrationArtifact artifact(
            String fileName, String modId, String version, List<ArbitrationArtifact.Break> breaks) {
        return new ArbitrationArtifact(
                fileName,
                DependencyClosureTest.sha(fileName),
                false,
                Optional.empty(),
                List.of(new ArbitrationArtifact.Member(modId, version, List.of(), breaks)));
    }
}
