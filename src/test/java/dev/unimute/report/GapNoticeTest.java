package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 缺口行的用例判两件事：<b>这一行怎么读</b>、<b>算不出来不许写成没有</b>。
 */
class GapNoticeTest {

    private static LoadReport fixture() {
        return new LoadReport(List.of(
                new LoadReport.Artifact(
                        "a.jar",
                        LoadReport.Loader.FABRIC,
                        LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(new LoadReport.Detail(
                                LoadReport.Kind.INJECTION, "m.a()V", LoadReport.StepStatus.APPLIED, null, null)),
                        LoadReport.Identity.of("ruby", "1.0.0", List.of("a"))),
                new LoadReport.Artifact(
                        "b.jar",
                        LoadReport.Loader.FORGE,
                        LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                        List.of(
                                new LoadReport.Detail(
                                        LoadReport.Kind.INJECTION,
                                        "m.b()V",
                                        LoadReport.StepStatus.APPLIED,
                                        null,
                                        null),
                                new LoadReport.Detail(
                                        LoadReport.Kind.INJECTION,
                                        "class_1234",
                                        LoadReport.StepStatus.GAP,
                                        "MIXIN_TARGET_CLASS_UNRESOLVED",
                                        "目标类不在本次索引里")),
                        LoadReport.Identity.of("cloth-config", "15.0.140", List.of())),
                new LoadReport.Artifact(
                        "c.jar",
                        LoadReport.Loader.FABRIC,
                        LoadReport.Verdict.REFUSED,
                        List.of(new LoadReport.Detail(
                                LoadReport.Kind.ARTIFACT,
                                "c.jar",
                                LoadReport.StepStatus.REFUSED,
                                "MOD_METADATA_MISSING",
                                "三份描述符都不在")),
                        LoadReport.Identity.of("broken", "0.1", List.of())),
                new LoadReport.Artifact(
                        "d.jar",
                        LoadReport.Loader.NEOFORGE,
                        LoadReport.Verdict.UNKNOWN,
                        List.of(new LoadReport.Detail(
                                LoadReport.Kind.ARTIFACT,
                                "d.jar",
                                LoadReport.StepStatus.UNKNOWN,
                                null,
                                "计划模式没有产出注入台账")),
                        LoadReport.Identity.of("quiet", "2.0", List.of()))));
    }

    @Test
    void everyArtifactGetsExactlyOneLine() {
        assertEquals(
                List.of(
                        "模组 ruby（a.jar）：没有缺口，声明的功能全部生效。游戏可以继续",
                        "模组 cloth-config（b.jar）：少了 1 项能力：这个模组要改的类不在加载器这次看到的游戏类里；"
                                + "游戏可以继续，相关功能不会生效。还能玩，缺的只是上面这几项",
                        "模组 broken（c.jar）：这次整个没有加载：这个模组没有加载器能读懂的描述文件，因此装不上；这是模组本身的问题，请向该模组作者报告。"
                                + "这件模组的任何功能都不会生效",
                        "模组 quiet（d.jar）：加载器没有算出这一件有没有缺口（不是「没有缺口」）。"
                                + "加载器还无法判断功能是否正常，逐条原因见加载报告"),
                GapNotice.rows(fixture()).stream().map(GapNotice.Row::line).toList(),
                "四件制品四种结论：一行一件，且「没有缺口」必须真的被写出来，不能靠不出声表示");
    }

    @Test
    void noticesLeaveOutOnlyTheArtifactsWithZeroGaps() {
        List<GapNotice.Row> notices = GapNotice.notices(fixture());
        assertEquals(
                List.of("b.jar", "c.jar", "d.jar"),
                notices.stream().map(GapNotice.Row::artifact).toList(),
                "全部生效的那一件不进提示，其余三件一件都不许漏");
        assertEquals(GapNotice.UNCOMPUTED, notices.get(2).gaps(), "算不出来是 -1，不是 0");
        assertEquals(0, GapNotice.rows(fixture()).get(0).gaps(), "确实没有缺口才是 0");
    }

    @Test
    void thePlayerLineCarriesNoCode() {
        for (GapNotice.Row row : GapNotice.rows(fixture())) {
            assertFalse(row.line().contains("MIXIN_TARGET"), "屏幕上说人话，码留给报告: " + row.line());
            assertFalse(row.line().contains("MOD_METADATA_MISSING"), "屏幕上说人话，码留给报告: " + row.line());
        }
        assertTrue(
                GapNotice.rows(fixture()).get(1).line().contains("少了 1 项能力"),
                "玩家要看到「少了多少」，不是「有缺口」");
    }
}
