package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.LoadReport;
import dev.unimute.failure.Refusals;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 整批拒绝那条路的结论必须**由明细推出**，不许是填出来的字面量。
 *
 * <p>为什么值得一条用例：{@link LoadReport.Verdict#REFUSED} 的语义是「这件没进运行期」，
 * 而它是报表里唯一一个「填错了会改变通过率」的字段。填值的人只要有一次手滑，一件被拒的制品
 * 就会以通过的样子进报表；推导不会手滑，所以这里钉两件事——**每一件的结论都能由它自己的明细重算出来**，
 * 以及**没有明细的那一件必须补一条拒绝明细**（零条明细不许当结论）。
 */
class RefusedReportVerdictDerivationTest {

    private static LoadReport report(Path directory) {
        LoadRefusal metadataMissing = new LoadRefusal(
                Refusals.MOD_METADATA_MISSING,
                "create-1.20.1.jar",
                "CLS-006",
                "制品缺少可判定的加载器元数据，无法确定它属于哪种来源格式，因此整件拒绝加载",
                new Attribution.SingleModArtifact(
                        "create", "fabric.mod.json / META-INF/mods.toml", List.of("fabric.mod.json")),
                false);
        // 两个制品：一个有拒绝记录点名，一个没有任何记录点名（整批拒绝里它照样占一行）。
        return LoadReportWriter.refused(
                List.of(metadataMissing),
                List.of(),
                List.of(directory.resolve("create-1.20.1.jar"), directory.resolve("broken.jar")));
    }

    @Test
    void everyRefusedRowCanBeRecomputedFromItsOwnDetails() {
        LoadReport report = report(Path.of("."));
        assertFalse(report.artifacts().isEmpty(), "两个制品必须各占一行，不许因为「整批拒绝」把它们并成一行");
        for (LoadReport.Artifact artifact : report.artifacts()) {
            assertEquals(
                    LoadReport.Verdict.REFUSED,
                    artifact.verdict(),
                    "没进运行期的制品只能是 REFUSED: " + artifact.name());
            assertEquals(
                    artifact.verdict(),
                    LoadReport.Artifact.deriveVerdict(artifact.details()),
                    "结论必须与它自己的明细重算结果一致——不一致说明这个值是被填进去的，不是推出来的: "
                            + artifact.name());
        }
    }

    @Test
    void aRowNobodyNamedStillCarriesRefusalEvidence() {
        LoadReport report = report(Path.of("."));
        LoadReport.Artifact unnamed = report.artifacts().stream()
                .filter(artifact -> artifact.name().equals(LoadReportWriter.undeclaredId("broken.jar")))
                .findFirst()
                .orElseThrow();
        assertFalse(
                unnamed.details().isEmpty(),
                "没有任何拒绝记录点名的制品也必须带一条明细：零条明细的 REFUSED 等于「结论是填的」");
        assertTrue(
                unnamed.details().stream().anyMatch(detail -> HostFailure.ARTIFACT_REFUSED_WITH_LOAD.equals(detail.code())),
                "那一条明细要写明结局是「随整批被拒」，否则读的人分不清它与「这一件自己有错」: "
                        + unnamed.details());
    }
}
