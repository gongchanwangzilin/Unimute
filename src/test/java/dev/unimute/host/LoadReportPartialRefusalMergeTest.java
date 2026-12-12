package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.LoadReport;
import dev.unimute.failure.Refusals;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 组模式里「已经放行的制品」与「逐条被拒的声明」必须落在**同一行**上。
 *
 * <p>真机 A 组（车万女仆 + 2 附属）实测：两件附属 + 本体一次加载，绑定阶段有逐条失败，装配时先给放行的
 * 那几件出了行，再把整批拒绝那一路的结果直接拼上来——而那一路按「每一件都被拒」给所有 jar 各开了一行，
 * 于是 {@code solmaid} 在同一份报表里出现两次，{@code LoadReport} 的不变式抛
 * {@code IllegalArgumentException: 同一件制品在一份报表里只能出现一次}，整份报表退回
 * 「每件一行 INTERNAL_DEFECT」的托底。玩家看到的是「报表装配失败」，真因是我们自己的记账 bug。
 *
 * <p>两条方向都测：能归到制品上的并进那一行（且性质是 GAP，不是 REFUSED——它已经进了运行期）；
 * 一条都归不到的不许被丢掉（合成一行「未归属」，条数写在名字里）。
 */
class LoadReportPartialRefusalMergeTest {

    private static LoadReport delivered() {
        return new LoadReport(List.of(new LoadReport.Artifact(
                "solmaid",
                LoadReport.Loader.FORGE,
                LoadReport.Verdict.FULLY_EFFECTIVE,
                List.of(new LoadReport.Detail(
                        LoadReport.Kind.INJECTION,
                        "注入 com.mastermarisa.solmaid.config.Settings",
                        LoadReport.StepStatus.APPLIED,
                        null,
                        "真的改写并加载了")))));
    }

    private static LoadRefusal refusalBelongingTo(String modId, String subject) {
        return new LoadRefusal(
                Refusals.UNMAPPED_DECLARATIONS,
                subject,
                "CLS-006",
                "制品里有一条声明没有映射到中间表示，这条声明没有落地，其余照常加载",
                new Attribution.SingleModArtifact(modId, "META-INF/mods.toml", List.of("META-INF/mods.toml")),
                false);
    }

    @Test
    void aLoadedArtifactKeepsExactlyOneRow() {
        LoadReport merged = LoadReportWriter.withPartialRefusals(
                delivered(), List.of(refusalBelongingTo("solmaid", "RegisterConfiguration")));

        assertEquals(1, merged.artifacts().size(), "同一件制品在一份报表里只许出现一次: "
                + merged.artifacts().stream().map(LoadReport.Artifact::name).toList());
        LoadReport.Artifact row = merged.artifacts().get(0);
        assertEquals("solmaid", row.name());
        assertEquals(2, row.details().size(), "注入明细与拒绝明细都要在: " + row.details());
        assertTrue(row.details().stream().anyMatch(detail -> detail.status() == LoadReport.StepStatus.GAP),
                "已放行的制品里被拒的声明记 GAP，不记 REFUSED: " + row.details());
        assertTrue(row.details().stream().anyMatch(detail -> detail.status() == LoadReport.StepStatus.APPLIED),
                "原先那条生效明细不许被吞掉: " + row.details());
        assertEquals(LoadReport.Verdict.PARTIALLY_EFFECTIVE, row.verdict(),
                "进了运行期但有缺口 = 部分生效（REFUSED 严格等于没进运行期）");
        assertEquals(row.verdict(), LoadReport.Artifact.deriveDelivered(row.details()),
                "结论必须与它自己的明细重算结果一致");
    }

    @Test
    void aRefusalThatBelongsToNoRowIsNotDropped() {
        LoadReport merged = LoadReportWriter.withPartialRefusals(
                delivered(), List.of(refusalBelongingTo("nobody", "UnknownDeclaration")));

        assertEquals(2, merged.artifacts().size(), "归不到制品的拒绝另占一行，不许消失: "
                + merged.artifacts().stream().map(LoadReport.Artifact::name).toList());
        LoadReport.Artifact unattributed = merged.artifacts().stream()
                .filter(artifact -> !artifact.name().equals("solmaid"))
                .findFirst()
                .orElseThrow();
        assertTrue(unattributed.name().contains("未归属"), unattributed.name());
        assertEquals(1, unattributed.details().size());
        assertEquals(Refusals.UNMAPPED_DECLARATIONS, unattributed.details().get(0).code());
        assertEquals(LoadReport.Verdict.REFUSED, unattributed.verdict());
    }
}
