package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * 报告句柄的会话边界：**新的一次启动不许看见上一次的报告**。
 *
 * <p>为什么这是产品判据而不是测试卫生：宿主支持同一进程里再次启动（启动器重开、沙盒重跑、
 * 一次探针在同一 JVM 里跑多件制品）。{@code ALREADY_PUBLISHED} 只挡住「一次启动发布两次」，
 * 挡不住「上一次的残留」——第二次启动的界面会拿着上一次的数字向玩家交代，而那个数字是别人的。
 *
 * <p>两向都测：①新会话之后必须先为空，且拿到的是自己那份；②一次启动内多次读仍共享同一个实例
 * （那条性质原本就有用例守着，这里不许因为加了会话边界而丢掉）。
 */
class LoadReportSessionTest {

    @Test
    void aSecondLaunchDoesNotSeeTheFirstLaunchesReport() {
        LoadReportHandle.startNewSession();
        LoadReport first = report("first");
        LoadReportHandle.publish(() -> first);
        assertSame(first, LoadReportHandle.current().orElseThrow(), "同一次启动内读到的必须是登记的那份");

        // 第二次启动：清在解析参数之前，所以此刻不该有任何报告。
        LoadReportHandle.startNewSession();
        assertTrue(LoadReportHandle.current().isEmpty(), "新一次启动在登记来源之前必须是空的，不许读上一次留下的那份");

        LoadReport second = report("second");
        LoadReportHandle.publish(() -> second);
        assertSame(second, LoadReportHandle.current().orElseThrow());
        assertNotSame(first, LoadReportHandle.current().orElseThrow(), "第二次启动必须拿到它自己那份，不是上一次的");
    }

    @Test
    void withinOneLaunchEveryReaderSharesTheSameEvaluatedReport() {
        LoadReportHandle.startNewSession();
        LoadReport report = report("once");
        AtomicInteger builds = new AtomicInteger();
        LoadReportHandle.publish(() -> {
            builds.incrementAndGet();
            return report;
        });

        assertSame(report, LoadReportHandle.current().orElseThrow());
        assertSame(report, LoadReportHandle.current().orElseThrow());
        assertEquals(1, builds.get(), "一次启动内来源只求值一次：界面与落盘拿到的是同一个实例");
    }

    @Test
    void aNewSessionAlsoForgetsTheDisabledManifestOfThePreviousOne() {
        LoadReportHandle.startNewSession();
        LoadReportHandle.publishDisabledManifest(
                Optional.of(Path.of("mods", "unimute-disabled", "1", "manifest.json")));
        assertTrue(LoadReportHandle.disabledManifest().isPresent(), "登记过的清单必须读得到");

        LoadReportHandle.startNewSession();

        assertTrue(LoadReportHandle.disabledManifest().isEmpty(),
                "上一次的禁用清单不许被这一次当成自己的：那会让模组屏指向别人的目录");
    }

    private static LoadReport report(String modId) {
        return new LoadReport(List.of(new LoadReport.Artifact(
                modId,
                LoadReport.Loader.FABRIC,
                LoadReport.Verdict.FULLY_EFFECTIVE,
                List.of(new LoadReport.Detail(
                        LoadReport.Kind.INJECTION, "net.minecraft.class_310#method_1551",
                        LoadReport.StepStatus.APPLIED, null, null)))));
    }
}
