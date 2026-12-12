package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.io.IOException;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 「一件都没装配出来」不许写成「每一件都被拒」。
 *
 * <p>这条不变式来自一次真实读错：启动死在 {@code HOST_LOADER_UNRESOLVED} 上，整批拒绝那一路把每一件
 * 都盖了 {@code Verdict.REFUSED} 与「本次加载整体拒绝」，于是「没跑起来」在报告里读成了「每一件都被拒了」。
 * 项目明令：没判决行一律记「没跑起来」，不许记「被拒绝」。
 *
 * <p>两个方向都钉住：空集合**走不通**拒绝那条路（否则复现旧形态），而新的整体状态在 JSON 里来回一趟不丢。
 */
class NothingAssembledReportTest {

    @Test
    void emptyRefusalSetIsNotABatchRefusal() {
        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class,
                () -> LoadReportWriter.refused(List.of(), List.of(), List.of()),
                "空拒绝集合必须被拒绝：摊成每件一行就是旧形态");
        assertTrue(refused.getMessage().contains("nothingAssembled"), refused.getMessage());
    }

    @Test
    void nothingAssembledCarriesCodeAndReasonAndNoArtifactRows() {
        LoadReport report = LoadReportWriter.nothingAssembled(
                "HOST_LOADER_UNRESOLVED", "宿主类加载器建不起来，一件制品都没有被交给加载器");

        assertFalse(report.assembled(), "没装配出制品时 assembled() 必须是 false");
        assertTrue(report.artifacts().isEmpty(), "没装配出制品时不许有任何制品行");
        LoadReport.NothingAssembled state = report.nothingAssembled().orElseThrow();
        assertEquals("HOST_LOADER_UNRESOLVED", state.code());
    }

    @Test
    void nothingAssembledSurvivesTheJsonRoundTrip() throws IOException {
        LoadReport report = LoadReportWriter.nothingAssembled("HOST_LOADER_UNRESOLVED", "宿主类加载器建不起来");

        LoadReport back = LoadReport.fromJson(report.toJson().toString());

        assertFalse(back.assembled());
        assertTrue(back.artifacts().isEmpty());
        assertEquals(
                report.nothingAssembled().orElseThrow().code(),
                back.nothingAssembled().orElseThrow().code());
    }

    @Test
    void aReportCannotClaimBothNothingAssembledAndArtifactRows() {
        // 夹具必须带一条 UNKNOWN 明细：Artifact 的三参守卫（ebb21da19）要求「判不了就写出为什么」，
        // 空明细会在构造处就抛，**永远到不了这条用例要验的报表级矛盾检查**——它从写下当天（1855b58bd）就没绿过。
        LoadReport.Artifact row = new LoadReport.Artifact(
                "example.jar",
                LoadReport.Loader.UNKNOWN,
                LoadReport.Verdict.UNKNOWN,
                List.of(new LoadReport.Detail(
                        LoadReport.Kind.INJECTION,
                        "example",
                        LoadReport.StepStatus.UNKNOWN,
                        null,
                        "夹具：这一步判不了，写出原因只为跨过 Artifact 的守卫，本用例验的是报表级矛盾")),
                new LoadReport.Identity("example", "1.0", List.of(), null));
        IllegalArgumentException contradiction = assertThrows(
                IllegalArgumentException.class,
                () -> new LoadReport(
                        List.of(row),
                        java.util.Optional.of(new LoadReport.NothingAssembled("HOST_LOADER_UNRESOLVED", "x"))));
        assertTrue(contradiction.getMessage().contains("自相矛盾"), contradiction.getMessage());
    }
}
