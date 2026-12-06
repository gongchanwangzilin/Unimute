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
     * 本类第一条断言建在「句柄现在是空的」上，而句柄是**进程级**静态状态：同一 JVM 里先跑过的任何一次
     * publish 都会让它读到别人的报告——同一份产品代码，只多一个 merge（用例执行顺序变了）就从绿变红。
     *
     * <p>前提必须由用它的人建立，不靠别人收拾干净。这里调产品的 {@code startNewSession()} 而不是
     * {@code reset()}：前者是「新的一次启动」那条不变式本身（宿主两个启动入口都在动手前调它），
     * 后者只是它的旧名字——用例要表达的是「这是一次新启动」，不是「把柜子擦一遍」。
     */
    @BeforeEach
    void freshSession() {
        LoadReportHandle.startNewSession();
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
