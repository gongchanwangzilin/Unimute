package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 「缺口数」与「落地程度」必须同源：**零缺口就该是 FULLY_EFFECTIVE**。
 *
 * <p>这条是被真实启动逼出来的。Create 6.0.8 那次装载里 `mixinextras gaps=0` 却在报表里判
 * `PARTIALLY_EFFECTIVE`——两个数出自两处判据：界面与日志上的「缺口」历来只数非 `ARTIFACT` 的损失，
 * 而判决把 `ARTIFACT` 那行（「这一件整体」的结论行）也折进了分母。读者看到的是
 * 「这件一点没缺，为什么不算完全生效」，而报表里没有任何一行能回答。
 *
 * <p>所以写死的口径：`ARTIFACT` 行只作交代，不参与判决。缺了它就会出现「零缺口 + 部分生效」这种
 * 既不进分子、也说不清原因的状态，最终后果是通过率永远上不去。
 */
class DeliveredVerdictMatchesGapsTest {

    private static LoadReport.Detail detail(LoadReport.Kind kind, LoadReport.StepStatus status, String code) {
        // 每一条都带人话理由：模型对 GAP/NOT_DISPATCHED 一类要求「说清成因」，空串会被构造期拒。
        return new LoadReport.Detail(kind, kind + " 的一条", status, code, "测试夹具：这一条的成因写在码里");
    }

    /** 只有正例 → 完全生效。 */
    @Test
    void onlyPositiveEvidenceIsFullyEffective() {
        List<LoadReport.Detail> details = List.of(
                detail(LoadReport.Kind.INJECTION, LoadReport.StepStatus.APPLIED, null),
                detail(LoadReport.Kind.ENTRYPOINT, LoadReport.StepStatus.APPLIED, null));
        assertEquals(LoadReport.Verdict.FULLY_EFFECTIVE, LoadReport.Artifact.deriveDelivered(details));
    }

    /** 有一条损失 → 部分生效，并且这条损失会被 `LoadReportHandle.lost` 数进缺口（两处判据一致）。 */
    @Test
    void oneLostDeclarationMakesItPartialAndIsCountedAsAGap() {
        List<LoadReport.Detail> details = new ArrayList<>(List.of(
                detail(LoadReport.Kind.INJECTION, LoadReport.StepStatus.APPLIED, null)));
        LoadReport.Detail lost = detail(LoadReport.Kind.GAP, LoadReport.StepStatus.GAP, "NESTED_JAR_UNSUPPORTED");
        details.add(lost);

        assertEquals(LoadReport.Verdict.PARTIALLY_EFFECTIVE, LoadReport.Artifact.deriveDelivered(details));
        assertEquals(true, dev.unimute.host.LoadReportHandle.lost(lost), "缺口数必须把这条数进去");
    }

    /**
     * `ARTIFACT` 那类负面明细**不改变判决**：它就是「这一件整体」的结论/交代行。
     *
     * <p>这就是 `mixinextras gaps=0` 判成部分生效的那条路：整体交代行被折进了分母。修好之后，
     * 零缺口与完全生效在同一件制品上必须同时成立。
     */
    @Test
    void artifactLevelRemarkDoesNotDowngradeAVerdict() {
        List<LoadReport.Detail> details = List.of(
                detail(LoadReport.Kind.ENTRYPOINT, LoadReport.StepStatus.APPLIED, null),
                detail(LoadReport.Kind.ARTIFACT, LoadReport.StepStatus.NOT_DISPATCHED, "SOMETHING_AT_ARTIFACT_LEVEL"));

        assertEquals(LoadReport.Verdict.FULLY_EFFECTIVE, LoadReport.Artifact.deriveDelivered(details),
                "整体交代行不该把零缺口的制品降成部分生效——否则「零缺口」这个数就没有任何后果");
    }

    /** 只剩交代行、没有任何落地证据 → 算不清，不许当成完全生效。 */
    @Test
    void onlyArtifactRemarksStayUnknown() {
        List<LoadReport.Detail> details = List.of(
                detail(LoadReport.Kind.ARTIFACT, LoadReport.StepStatus.APPLIED, null));
        assertEquals(LoadReport.Verdict.UNKNOWN, LoadReport.Artifact.deriveDelivered(details));
    }
}
