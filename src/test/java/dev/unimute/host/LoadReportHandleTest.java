package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 报告句柄：「界面先读、落盘后读」必须拿到<b>同一个对象</b>，而不是同一套算法算两遍。
 *
 * <p>这就是那条要求的机器形态——{@code unimute-report.json} 与游戏里那一屏数字同源。
 */
class LoadReportHandleTest {

    /**
     * 句柄是**进程级**静态状态，本类第一条断言就建在「它现在是空的」上。
     *
     * <p>不清的话，同一 JVM 里先跑过的任何一次 {@code publish} 都会让它读到别人的报告：同一份产品代码，
     * 只多一个 merge（用例执行顺序变了）就从绿变红——<b>不定态红</b>。断言「还没登记来源时必须为空」
     * 是这条用例的前提，前提必须由它自己建立，不能靠别人收拾干净。
     *
     * <p>用 {@code reset()} 而不是某个「新会话」API：今天句柄只暴露这一个清扫入口；
     * 等产品给出「新的一次启动」那一语义（{@code startNewSession}）时，这一行换成它即可，断言不必动。
     */
    @BeforeEach
    void freshHandle() {
        LoadReportHandle.reset();
    }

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
