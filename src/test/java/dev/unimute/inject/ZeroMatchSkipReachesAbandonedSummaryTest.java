package dev.unimute.inject;

import dev.unimute.failure.LoadReport;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 零匹配的那条 {@code SKIPPED} 台账要一路走到玩家能看见的地方。
 *
 * <p>台账是给我们看的，启动摘要里「本次加载我们放弃了什么」那一节是给玩家看的。
 * 上游允许「不写 require 就零匹配也不报错」，但**不报错与不告诉人是两件事**：
 * 少了一处注入这件事必须有一行，写清是哪个制品的哪个注入点、为什么放过。
 */
class ZeroMatchSkipReachesAbandonedSummaryTest {

    private static InjectionEngine.LedgerEntry zeroMatchSkipped(String detail) {
        return new InjectionEngine.LedgerEntry(
                "com.example.mixin.ClientMixin",
                "Inject",
                "INJECT",
                "net.minecraft.class_310",
                "tick()V",
                "@At(\"INVOKE\")",
                "",
                InjectionEngine.Status.SKIPPED,
                "",
                "",
                detail);
    }

    private static final String REASON =
            "零匹配，按上游宽容放行：这条注入没有声明 require（上游缺省 0 = 没有计数要求），"
                    + "注入点在 tick()V 里一处都没匹配；功能缺席这件事记在这一行上，不静默";

    @Test
    void zeroMatchSkipBecomesASummaryLineNamingTheTarget() {
        LoadReport.Detail detail =
                InjectionDetails.of(new InjectionEngine.Outcome(Map.of(), List.of(zeroMatchSkipped(REASON)))).get(0);

        assertEquals(LoadReport.StepStatus.SKIPPED, detail.status());
        assertNull(detail.code(), "零匹配不是拒绝，不该借一个拒绝码出来");
        assertTrue(detail.detail().contains("零匹配"), detail.detail());
        assertTrue(detail.detail().contains("宽容放行"), detail.detail());

        LoadReport report = new LoadReport(List.of(new LoadReport.Artifact(
                "example-mod.jar",
                LoadReport.Loader.FABRIC,
                LoadReport.Artifact.deriveVerdict(List.of(detail)),
                List.of(detail))));
        List<String> lines = report.abandonedLines();

        assertEquals(1, lines.size(), "一件制品一行结论，跳过的那行不许被聚合掉");
        String line = lines.get(0);
        assertTrue(line.contains("example-mod.jar"), line);
        assertTrue(line.contains("注入"), line);
        assertTrue(line.contains("net.minecraft.class_310#tick()V"), line);
        assertTrue(line.contains("有意跳过"), line);
        assertTrue(line.contains("零匹配"), "摘要只写「有意跳过」而不写为什么，等于没说：" + line);
        assertTrue(line.contains("宽容放行"), line);
    }

    @Test
    void skipWithoutAReasonCannotReachTheSummary() {
        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> InjectionDetails.of(new InjectionEngine.Outcome(Map.of(), List.of(zeroMatchSkipped("")))));

        assertTrue(thrown.getMessage().contains("跳过没有写理由"), thrown.getMessage());
    }
}
