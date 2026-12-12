package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.unimute.failure.LoadReport.Artifact;
import dev.unimute.failure.LoadReport.Loader;
import dev.unimute.failure.LoadReport.Summary;
import dev.unimute.failure.LoadReport.Verdict;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * {@link LoadReport#summary()} 的三数与各栏计数一致。
 *
 * <p>为什么这条用例存在：界面/启动器上的 {@code Mods: <loaded>/<total> (gaps: N)} 只能有一个合成点，
 * 而「三个数对不上」在界面上表现为「加载器数错了」，比不显示更糟。所以这里用<b>与 summary() 无关的手写计数</b>
 * 逐栏数一遍，再与它比对——不是断言「非零」。
 *
 * <p>口径（也是 {@code summary()} 的 javadoc 口径）：{@code loaded = FULLY + PARTIALLY}，
 * {@code gaps = PARTIALLY 件数}，{@code REFUSED} 不计入 {@code loaded}（它没进运行期）。
 */
class LoadReportSummaryTest {

    @Test
    void theThreeCountsMatchPerVerdictTally() {
        List<Artifact> artifacts = List.of(
                artifact("a", Verdict.FULLY_EFFECTIVE),
                artifact("b", Verdict.FULLY_EFFECTIVE),
                artifact("c", Verdict.REFUSED));

        Summary summary = new LoadReport(artifacts, Optional.empty()).summary();

        int full = 0;
        int partial = 0;
        for (Artifact artifact : artifacts) {
            if (artifact.verdict() == Verdict.FULLY_EFFECTIVE) {
                full++;
            } else if (artifact.verdict() == Verdict.PARTIALLY_EFFECTIVE) {
                partial++;
            }
        }

        assertEquals(full + partial, summary.loaded(), "loaded 必须等于 FULLY + PARTIALLY 的手写计数");
        assertEquals(artifacts.size(), summary.total(), "total 必须等于件数");
        assertEquals(partial, summary.gaps(), "gaps 必须等于 PARTIALLY 的手写计数");
    }

    @Test
    void refusedArtifactsAreNotCountedAsLoaded() {
        List<Artifact> artifacts = List.of(
                artifact("ok", Verdict.FULLY_EFFECTIVE),
                artifact("no", Verdict.REFUSED));

        Summary summary = new LoadReport(artifacts, Optional.empty()).summary();

        assertEquals(2, summary.total(), "两件都要算进 total");
        assertEquals(1, summary.loaded(), "被拒的那件没进运行期，不许算进 loaded（否则界面对玩家撒谎）");
        assertEquals(0, summary.gaps(), "没有 PARTIALLY 件时 gaps 必须是 0");
    }

    private static Artifact artifact(String name, Verdict verdict) {
        return new Artifact(name, Loader.FORGE, verdict, List.of());
    }
}
