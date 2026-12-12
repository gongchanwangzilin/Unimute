package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 模组列表的用例判三件事：<b>一行一件</b>、<b>被谁禁的说得出来</b>、
 * <b>「禁用了但它还是进了运行期」必须被当成我们的缺陷报出来</b>。
 */
class ModListPageTest {

    private static LoadReport report() {
        return new LoadReport(List.of(
                new LoadReport.Artifact(
                        "ruby.jar",
                        LoadReport.Loader.FABRIC,
                        LoadReport.Verdict.FULLY_EFFECTIVE,
                        List.of(new LoadReport.Detail(
                                LoadReport.Kind.INJECTION, "m.a()V", LoadReport.StepStatus.APPLIED, null, null)),
                        LoadReport.Identity.of("ruby", "1.0.0", List.of("a"))),
                new LoadReport.Artifact(
                        "cloth.jar",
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
                        "sodium.jar",
                        LoadReport.Loader.FABRIC,
                        LoadReport.Verdict.PARTIALLY_EFFECTIVE,
                        List.of(new LoadReport.Detail(
                                LoadReport.Kind.ENTRYPOINT,
                                "onInitialize",
                                LoadReport.StepStatus.NOT_DISPATCHED,
                                "ENTRYPOINT_NOT_REACHED",
                                "声明了入口点，本次没跑到")),
                        LoadReport.Identity.of("sodium", "0.5.8", List.of()))));
    }

    private static final List<ModListPage.Disabled> DISABLED = List.of(
            new ModListPage.Disabled("sodium.jar", "你", "和 iris 抢同一处渲染，先关掉试试"));

    @Test
    void oneRowPerArtifactWithFormatGapsAndSwitch() {
        List<ModListPage.Row> rows = ModListPage.rows(report(), DISABLED);
        assertEquals(3, rows.size(), "三件制品三行，谁都不许被省掉");
        assertEquals(List.of("cloth.jar", "ruby.jar", "sodium.jar"),
                rows.stream().map(ModListPage.Row::artifact).toList(),
                "顺序跟报告一致（LoadReport 自己按制品名排序，本页不再重排）");
        assertEquals(ModListPage.Format.FORGE, rows.get(0).format(), "Forge 料答 Forge：来源格式按制品自己算");
        assertEquals(ModListPage.Format.FABRIC, rows.get(1).format());
        assertEquals(1, rows.get(0).gaps(), "缺口按明细数，不按「有没有缺口」压成一个布尔");
        assertEquals(0, rows.get(1).gaps());
        assertNull(rows.get(1).disabled(), "没禁用的那一件不许被写成禁用");
        assertEquals("已启用", rows.get(1).switchLabel());
    }

    @Test
    void theDisabledRowSaysWhoTurnedItOffAndWhy() {
        ModListPage.Row sodium = ModListPage.rows(report(), DISABLED).get(2);
        assertEquals("已禁用（你：和 iris 抢同一处渲染，先关掉试试）", sodium.switchLabel(),
                "「被谁禁的」与「为什么」必须同格出现：只说禁用，玩家会以为文件被删了");
    }

    @Test
    void disabledButStillLoadedIsReportedAsOurDefect() {
        List<ModListPage.Row> rows = ModListPage.rows(report(), DISABLED);
        assertEquals(ModListPage.CODE_DISABLED_BUT_LOADED, rows.get(2).code(),
                "报告说它进了运行期，那禁用就是没生效——这是我方缺陷，不许当成玩家操作错了");
        String text = ModListPage.text(rows);
        assertTrue(text.contains("共 3 件，启用 2 件，禁用 1 件"), "汇总按禁用清单计数: " + text);
        assertTrue(text.contains("这是加载器的缺陷，不是你的操作错了"), "玩家读到的必须是我们认账");
        assertTrue(text.contains("码 " + ModListPage.CODE_DISABLED_BUT_LOADED), "带码，报表按码聚合");
    }

    @Test
    void theDisableManifestIsReadWithoutGuessing(@TempDir java.nio.file.Path directory) throws Exception {
        java.nio.file.Path manifest = directory.resolve("manifest.json");
        java.nio.file.Files.writeString(manifest, """
                {"version": 1, "entries": [
                  {"artifact": "sodium.jar", "reason": "和 iris 抢渲染", "disposition": "MOVED"},
                  {"reason": "缺 artifact 字段", "disposition": "MOVED"}
                ]}
                """, java.nio.charset.StandardCharsets.UTF_8);
        List<ModListPage.Disabled> disabled = ModListPage.readManifest(manifest);
        assertEquals(2, disabled.size(), "两条都要出现：写坏的那一条不许被静默跳过");
        assertEquals("sodium.jar", disabled.get(0).artifact());
        assertEquals("和 iris 抢渲染", disabled.get(0).reason());
        assertTrue(disabled.get(1).artifact().contains("没写制品名"), "缺字段要看得见: " + disabled.get(1).artifact());
    }

    @Test
    void aDisabledArtifactMissingFromTheReportStillGetsARow() {
        List<ModListPage.Row> rows = ModListPage.rows(
                report(), List.of(new ModListPage.Disabled("ghost.jar", "冲突裁决", "另一件装不上")));
        ModListPage.Row ghost = rows.get(rows.size() - 1);
        assertEquals("ghost.jar", ghost.artifact(), "装着的文件不许从列表里消失，否则玩家会以为它没了");
        assertEquals(ModListPage.UNCARRIED, ghost.modId());
        assertEquals(GapNotice.UNCOMPUTED, ghost.gaps(), "报告没这一件就是算不出来，不是 0");
        assertNull(ghost.code(), "报告里没有它 = 禁用确实生效，不是异常");
    }
}
