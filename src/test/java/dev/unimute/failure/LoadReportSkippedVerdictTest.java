package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code SKIPPED} 属于「没生效」：缺口件不许被算成 PASS。
 *
 * <p>两条用例的唯一变量就是那条 {@code SKIPPED}——只有 {@code APPLIED} 时记满效，加一条零匹配的
 * 宽容跳过就记部分生效。这条判据此前是常量：负例计数只看 {@code negative()}，
 * 于是「一条 APPLIED + 一条 SKIPPED」推出 {@code FULLY_EFFECTIVE}，而同一份报告的
 * 「我们放弃了什么」那一节又列着那一处——结论行与明细互相打脸，且是把缺口算成 PASS。
 */
class LoadReportSkippedVerdictTest {

    private static final String MOD = "examplemod.jar";

    @Test
    void appliedAloneIsFullyEffective() {
        LoadReport.Artifact artifact = artifact(List.of(
                new LoadReport.Detail(LoadReport.Kind.INJECTION, "tick()V", LoadReport.StepStatus.APPLIED, null, null)));

        assertEquals(LoadReport.Verdict.FULLY_EFFECTIVE, artifact.verdict());
        assertTrue(
                new LoadReport(List.of(artifact)).abandonedLines().stream()
                        .allMatch(line -> line.contains("全部生效")),
                "没有放弃任何东西时不该出现放弃行");
    }

    @Test
    void appliedPlusSkippedIsPartiallyEffectiveAndSaysWhatItGaveUp() {
        LoadReport.Artifact artifact = artifact(List.of(
                new LoadReport.Detail(LoadReport.Kind.INJECTION, "tick()V", LoadReport.StepStatus.APPLIED, null, null),
                new LoadReport.Detail(
                        LoadReport.Kind.INJECTION,
                        "render()V",
                        LoadReport.StepStatus.SKIPPED,
                        null,
                        "零匹配，按上游 require=0 的宽容放行，这一处注入没有落地")));

        assertEquals(
                LoadReport.Verdict.PARTIALLY_EFFECTIVE, artifact.verdict(),
                "有一条注入没落地，整件就不能记满效——缺口不是通过");
        String abandoned = String.join("\n", new LoadReport(List.of(artifact)).abandonedLines());
        assertTrue(abandoned.contains("render()V"), "放弃行必须点名那一处，实际: " + abandoned);
    }

    private static LoadReport.Artifact artifact(List<LoadReport.Detail> details) {
        LoadReport.Verdict verdict = LoadReport.Artifact.deriveVerdict(details);
        // 结论由明细推出，但构造器还要能接受它（部分生效必须能指出差在哪），这里一并验过。
        return new LoadReport.Artifact(MOD, LoadReport.Loader.FABRIC, verdict, details);
    }
}
