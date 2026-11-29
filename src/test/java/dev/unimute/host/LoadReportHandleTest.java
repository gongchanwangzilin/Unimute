package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * 报告句柄：「界面先读、落盘后读」必须拿到<b>同一个对象</b>，而不是同一套算法算两遍。
 *
 * <p>这就是那条要求的机器形态——{@code unimute-report.json} 与游戏里那一屏数字同源。
 */
class LoadReportHandleTest {

    @Test
    void laterReadersShareTheFirstEvaluationInsteadOfRebuildingTheReport() {
        assertTrue(LoadReportHandle.current().isEmpty(), "还没登记来源时必须为空，由界面翻成 UNKNOWN");
        LoadReport report = new LoadReport(List.of(new LoadReport.Artifact(
                "sodium",
                LoadReport.Loader.FABRIC,
                LoadReport.Verdict.FULLY_EFFECTIVE,
                List.of(new LoadReport.Detail(
                        LoadReport.Kind.INJECTION, "net.minecraft.class_310#method_1551",
                        LoadReport.StepStatus.APPLIED, null, null)))));
        AtomicInteger builds = new AtomicInteger();
        LoadReportHandle.publish(() -> {
            builds.incrementAndGet();
            return report;
        });
        assertSame(report, LoadReportHandle.current().orElseThrow());
        assertSame(report, LoadReportHandle.current().orElseThrow());
        assertEquals(1, builds.get(), "来源只求值一次：界面与落盘拿到的是同一个实例");
        assertThrows(IllegalStateException.class, () -> LoadReportHandle.publish(() -> report));
    }
}
