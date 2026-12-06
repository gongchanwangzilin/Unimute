package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.unimute.failure.LoadReport;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 模组屏左列第一行：{@code Mods: <loaded>/<total> (gaps: N mods)}。
 *
 * <h2>修的是什么</h2>
 *
 * <p>这一行此前不存在：屏幕上有「Loaded: N artifact(s)」这类明细，但玩家要的是抬头就能读的一行
 * ——进了几件、共几件、其中带缺口几件。三个数不许在这里另算一遍，{@link LoadReport#summary()} 是唯一合成点
 * （{@code host/**} 只转发）。所以本用例的判据是「等于报告自己算出来的那三个数」，而不是「等于我期望的常数」。
 *
 * <h2>三条</h2>
 *
 * <ol>
 *   <li>正例：{@code FULLY_EFFECTIVE + PARTIALLY_EFFECTIVE} 进 {@code loaded}，带缺口件数进 {@code gaps}；</li>
 *   <li>反例：被拒的那件**不许**算进 {@code loaded}——把它算成「已加载」是玩家唯一能看见的那行数字在撒谎；</li>
 *   <li>报告对象缺失时整行 {@code UNKNOWN}，而不是看起来一切正常的 {@code 0/0 (gaps: 0 mods)}。</li>
 * </ol>
 */
class ModsCountsLineTest {

    private static LoadReport.Detail applied(String subject) {
        return new LoadReport.Detail(
                LoadReport.Kind.INJECTION, subject, LoadReport.StepStatus.APPLIED, null, null);
    }

    private static LoadReport.Detail gap(String code, String reason) {
        return new LoadReport.Detail(LoadReport.Kind.GAP, "biome", LoadReport.StepStatus.GAP, code, reason);
    }

    private static LoadReport.Detail refusal(String code, String reason) {
        return new LoadReport.Detail(
                LoadReport.Kind.ARTIFACT, "iris.jar", LoadReport.StepStatus.REFUSED, code, reason);
    }

    /** 一件全效、一件部分生效、一件被拒：{@code loaded=2 total=3 gaps=1}。 */
    private static LoadReport sample() {
        return new LoadReport(List.of(
                new LoadReport.Artifact(
                        "create", LoadReport.Loader.FORGE, LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(applied("net.minecraft.class_310#method_1551"))),
                new LoadReport.Artifact(
                        "sodium", LoadReport.Loader.FABRIC, LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                        List.of(gap("MIXIN_SLICE_UNSUPPORTED", "切片端点没有被我们承载"))),
                new LoadReport.Artifact(
                        "iris", LoadReport.Loader.NEOFORGE, LoadReport.Verdict.REFUSED,
                        List.of(refusal("MOD_METADATA_MISSING", "元数据里没有 modLoader 声明")))));
    }

    @Test
    void countsComeFromTheReportsOwnSummaryNotFromASecondCalculation() {
        LoadReport report = sample();
        LoadReport.Summary summary = report.summary();

        assertEquals(2, summary.loaded(), "全效 + 部分生效 = 进运行期两件");
        assertEquals(3, summary.total(), "三件制品都在报告里");
        assertEquals(1, summary.gaps(), "带缺口的是那件部分生效的");
        assertEquals(
                "Mods: 2/3 (gaps: 1 mods)",
                LoadOutcomeModel.countsLine(summary),
                "这一行的三个数必须就是报告算出来的那三个");
    }

    @Test
    void aRefusedArtifactNeverCountsAsLoaded() {
        LoadReport.Summary summary = sample().summary();

        assertNotEquals(
                summary.total(),
                summary.loaded(),
                "三件里有一件被拒：把它算成已加载，界面上的 loaded/total 就在撒谎");
        String line = LoadOutcomeModel.countsLine(summary);
        assertEquals("Mods: 2/3 (gaps: 1 mods)", line, "被拒那件既不在分子里，也不在 gaps 里：" + line);
    }

    @Test
    void anUnavailableReportSaysUnknownInsteadOfZero() {
        String line = LoadOutcomeModel.countsLineUnavailable();

        assertEquals("Mods: UNKNOWN/UNKNOWN (gaps: UNKNOWN)", line);
        assertNotEquals(
                "Mods: 0/0 (gaps: 0 mods)",
                line,
                "报告没发布时写 0/0 是最坏的假话：玩家会以为自己什么都没少");
    }

    @Test
    void aMissingSummaryIsNotSilentlyTreatedAsEmpty() {
        assertThrows(
                NullPointerException.class,
                () -> LoadOutcomeModel.countsLine(null),
                "没有 Summary 就走 UNKNOWN 那条路（countsLineUnavailable），不许在这里编一个 0/0");
    }
}
