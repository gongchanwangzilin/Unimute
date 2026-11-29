package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code SUPERSEDED} 是独立的一档：本来做了、后来被覆盖，既不能记 {@code APPLIED} 也不能记拒绝。
 *
 * <p>形态来源：同一方法上 A 的 {@code @Overwrite} 会把 B 已插入的回调整块换掉，两条账各记
 * {@code APPLIED}——不崩、静默少功能、台账全绿。玩家少的是功能，而摘要里一个字都没有。
 */
class LoadReportSupersededTest {

    @Test
    void supersededSiteKeepsTheArtifactOffFullyEffective() {
        LoadReport.Artifact artifact = new LoadReport.Artifact(
                "overwritten.jar",
                LoadReport.Loader.FABRIC,
                LoadReport.Artifact.deriveVerdict(List.of(
                        new LoadReport.Detail(
                                LoadReport.Kind.INJECTION, "tick()V", LoadReport.StepStatus.APPLIED, null, null),
                        new LoadReport.Detail(
                                LoadReport.Kind.INJECTION,
                                "render()V",
                                LoadReport.StepStatus.SUPERSEDED,
                                null,
                                "落点被同一方法上另一处 @Overwrite 覆盖，我们的注入没有生效"))),
                List.of(
                        new LoadReport.Detail(
                                LoadReport.Kind.INJECTION, "tick()V", LoadReport.StepStatus.APPLIED, null, null),
                        new LoadReport.Detail(
                                LoadReport.Kind.INJECTION,
                                "render()V",
                                LoadReport.StepStatus.SUPERSEDED,
                                null,
                                "落点被同一方法上另一处 @Overwrite 覆盖，我们的注入没有生效")));

        assertEquals(
                LoadReport.Verdict.PARTIALLY_EFFECTIVE, artifact.verdict(),
                "有一处被覆盖，整件就不能记满效");
        String abandoned = String.join("\n", new LoadReport(List.of(artifact)).abandonedLines());
        assertTrue(abandoned.contains("render()V"), "放弃行必须点名被覆盖的那一处，实际: " + abandoned);
    }

    /** 独立值：不许被当成生效，也不许被当成拒绝。 */
    @Test
    void supersededIsNeitherPositiveNorNegative() {
        assertEquals(false, LoadReport.StepStatus.SUPERSEDED.positive(), "被覆盖不是生效");
        assertEquals(false, LoadReport.StepStatus.SUPERSEDED.negative(), "被覆盖不是拒绝/缺口");
        assertEquals(true, LoadReport.StepStatus.SUPERSEDED.notEffective(), "但它确实没落地");
    }
}
