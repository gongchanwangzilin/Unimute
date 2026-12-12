package dev.unimute.host.builtin;

import dev.unimute.failure.HostCodes;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 「本次加载放弃了什么」这一屏的数字与行：必须与报告对象（也就是 {@code unimute-report.json}）逐项一致。
 *
 * <p>这三条对应用户提的三件事：数字同源、被拒的模组也占一行、算不出来就写 UNKNOWN。
 */
class LoadOutcomeModelTest {

    private static LoadReport.Detail applied(String subject) {
        return new LoadReport.Detail(LoadReport.Kind.INJECTION, subject, LoadReport.StepStatus.APPLIED, null, null);
    }

    private static LoadReport.Detail gap(String subject, String code, String reason) {
        return new LoadReport.Detail(LoadReport.Kind.GAP, subject, LoadReport.StepStatus.GAP, code, reason);
    }

    private static LoadReport.Detail refused(String subject, String code, String reason) {
        return new LoadReport.Detail(LoadReport.Kind.ARTIFACT, subject, LoadReport.StepStatus.REFUSED, code, reason);
    }

    private static LoadReport.Detail unobservable(String subject, String reason) {
        return new LoadReport.Detail(LoadReport.Kind.INJECTION, subject, LoadReport.StepStatus.UNKNOWN, null, reason);
    }

    private static LoadReport sample() {
        return new LoadReport(List.of(
                new LoadReport.Artifact(
                        "create",
                        LoadReport.Loader.FORGE,
                        LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                        List.of(
                                applied("net.minecraft.class_310#method_1551"),
                                gap("@Slice(from, to) 两端都没写", "MIXIN_SLICE_UNSUPPORTED",
                                        "切片端点没有被我们承载，这一处注入没有落下去"))),
                new LoadReport.Artifact(
                        "sodium", LoadReport.Loader.FABRIC, LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(applied("net.minecraft.class_310#method_1551"))),
                new LoadReport.Artifact(
                        "iris",
                        LoadReport.Loader.NEOFORGE,
                        LoadReport.Verdict.REFUSED,
                        List.of(refused("clause=CLS-006 subject=iris.jar", "MOD_METADATA_MISSING",
                                "元数据里没有 modLoader 声明，我们不猜它属于哪个加载器")))));
    }

    @Test
    void numbersComeFromTheSameObjectThatIsWrittenToTheReportFile() throws java.io.IOException {
        LoadReport inMemory = sample();
        LoadReport fromDisk = LoadReport.fromJson(inMemory.toJson().toString());
        LoadOutcomeModel model = LoadOutcomeModel.from(Optional.of(fromDisk));
        assertEquals(
                inMemory.verdictCounts().get(LoadReport.Verdict.REFUSED).intValue(),
                model.refused(),
                "被拒的件数必须是报告里 REFUSED 的件数");
        long lostDetails = inMemory.artifacts().stream()
                .flatMap(artifact -> artifact.details().stream())
                .filter(detail -> detail.status().negative()
                        || detail.status() == LoadReport.StepStatus.LOCATED
                        || detail.status() == LoadReport.StepStatus.SKIPPED
                        || detail.status() == LoadReport.StepStatus.UNKNOWN)
                .filter(detail -> detail.kind() != LoadReport.Kind.ARTIFACT)
                .count();
        assertEquals((int) lostDetails, model.gaps(), "放弃的能力条数必须是报告里没生效的那些明细（制品级拒绝另计）");
        assertEquals("加载报告：放弃 1 项能力 / 拒绝 1 个模组", model.buttonLabel());
        assertTrue(model.headline().contains("放弃 1 项能力"), model.headline());
        assertTrue(model.headline().contains("拒绝 1 个模组"), model.headline());
        assertNull(model.unknownCode(), "能算出来时不许带 UNKNOWN 码");
    }

    @Test
    void refusedArtifactOccupiesARowJustLikeTheOnesThatLoaded() {
        LoadOutcomeModel model = LoadOutcomeModel.from(Optional.of(sample()));
        assertEquals(3, model.lines().size(), "三件制品三行：只列成功的那两行就是把拒绝藏起来");
        LoadOutcomeModel.Row iris = model.rows().stream()
                .filter(row -> row.artifact().equals("iris"))
                .findFirst()
                .orElseThrow();
        assertEquals("REFUSED", iris.status());
        assertTrue(iris.line().contains("MOD_METADATA_MISSING"), iris.line());
        assertTrue(iris.line().contains("元数据里没有 modLoader 声明"), iris.line());
        LoadOutcomeModel.Row create = model.rows().stream()
                .filter(row -> row.artifact().equals("create"))
                .findFirst()
                .orElseThrow();
        assertEquals("PARTIALLY_EFFECTIVE（加载器能力缺口）", create.status(), "缺口件是债，不是 PASS");
        assertTrue(create.line().contains("MIXIN_SLICE_UNSUPPORTED"), create.line());
        LoadOutcomeModel.Row sodium = model.rows().stream()
                .filter(row -> row.artifact().equals("sodium"))
                .findFirst()
                .orElseThrow();
        assertEquals("PASS", sodium.status());
        assertEquals("", sodium.missing(), "没有损失的那一行不许编出一条缺什么");
    }

    @Test
    void reportThatCannotBeComputedShowsUnknownInsteadOfZero() {
        LoadOutcomeModel model = LoadOutcomeModel.from(Optional.empty());
        assertTrue(model.unknownCode().startsWith(HostCodes.UI_LOAD_REPORT_UNAVAILABLE), model.unknownCode());
        assertTrue(model.headline().contains("UNKNOWN"), model.headline());
        assertTrue(model.buttonLabel().contains("UNKNOWN"), model.buttonLabel());
        assertTrue(model.rows().isEmpty());
        assertFalse(model.lines().isEmpty(), "算不出来也要有一行码，不许留空屏");
        assertTrue(model.lines().get(0).startsWith(HostCodes.UI_LOAD_REPORT_UNAVAILABLE), model.lines().get(0));
    }

    @Test
    void artifactThatCannotBeJudgedIsARowTooAndIsCounted() {
        LoadReport undecidable = new LoadReport(List.of(new LoadReport.Artifact(
                "appleskin",
                LoadReport.Loader.FABRIC,
                LoadReport.Verdict.UNKNOWN,
                List.of(unobservable("net.minecraft.class_327#method_1727", "注入台账里没有这一条的任何记录")))));
        LoadOutcomeModel model = LoadOutcomeModel.from(Optional.of(undecidable));
        assertEquals(1, model.rows().size());
        assertEquals("UNKNOWN", model.rows().get(0).status());
        assertEquals(1, model.unknown());
        assertTrue(model.headline().contains("其中 1 件算不出来"), model.headline());
        assertTrue(model.lines().get(0).contains("注入台账里没有这一条"), model.lines().get(0));
    }

    @Test
    void pagesCoverEveryRowAndRefuseToRenderAnEmptyPageInsteadOfDroppingRows() {
        LoadOutcomeModel model = LoadOutcomeModel.from(Optional.of(sample()));
        List<String> display = model.displayLines(String::length, 1000);
        assertEquals(model.lines(), display, "宽度够时一行一件制品，一行都不许合并");
        assertEquals(9, LoadOutcomeModel.rowsPerPage(90, 10));
        assertEquals(2, LoadOutcomeModel.pageCount(3, 2), "三行两行一页就是两页，不许因为除法把最后一行挤掉");
        assertEquals(3, LoadOutcomeModel.pageCount(3, 1));
        assertEquals(
                display,
                List.of(
                        LoadOutcomeModel.page(display, 0, 2).get(0),
                        LoadOutcomeModel.page(display, 0, 2).get(1),
                        LoadOutcomeModel.page(display, 1, 2).get(0)),
                "分页只是切分，不许改写或丢掉任何一行");
        assertThrows(IllegalArgumentException.class, () -> LoadOutcomeModel.page(display, 2, 2));
        assertThrows(IllegalArgumentException.class, () -> LoadOutcomeModel.page(display, 0, 0));
    }

    @Test
    void narrowScreenWrapsInsteadOfTruncatingTheReason() {
        LoadOutcomeModel model = LoadOutcomeModel.from(Optional.of(sample()));
        List<String> narrow = model.displayLines(String::length, 30);
        assertTrue(narrow.size() > model.lines().size(), "窄屏必须折行，而不是截断：截掉的正好是「缺了什么」");
        StringBuilder rejoined = new StringBuilder();
        for (String line : narrow) {
            rejoined.append(line.startsWith("    ") ? line.substring(4) : line);
        }
        assertEquals(String.join("", model.lines()), rejoined.toString(), "折行只插入换行与缩进，不许吃掉任何字符");
    }
}
