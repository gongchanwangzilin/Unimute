package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 缺映射表要「带码拒绝」，不许裸 NPE。
 *
 * <p>为什么这条重要：在「拒绝还是崩溃」的三项判据里，裸 {@code NullPointerException} 与「我们崩了」
 * 分不开（退出码一样、都没有判决行），而这条事实其实是「我们知道缺什么」。真实事故：今天的启动在
 * {@code HostLauncher.launch:150} → {@code IntermediaryNames.load:60} 抛了 {@code NPE: tiny}。
 */
class MappingsAbsentRefusalTest {

    @Test
    void launchRefusesWithoutMappingsInsteadOfThrowingNullPointer() {
        HostLauncher.LaunchRefused refused = assertThrows(HostLauncher.LaunchRefused.class,
                () -> HostLauncher.launch(
                        List.of("--version", "1.20.1"),
                        Path.of("does-not-exist-client.jar"),
                        null,
                        List.of(),
                        List.of(),
                        line -> { }),
                "缺映射表必须带码拒绝，不许让下一条语句抛裸 NPE");
        assertEquals("MAPPINGS_ABSENT", refused.code());
        assertEquals(dev.unimute.failure.FailureKind.LOADER_DEFECT, refused.kind(),
                "映射表由启动方提供，模组没参与这一步——归加载器缺陷");
        assertTrue(refused.getMessage().contains("MAPPINGS_ABSENT"), refused.getMessage());
    }

    /**
     * 装配期任意一处拒绝，报告来源必须**已经登记**。
     *
     * <p>真实事故：第二次真启动走到注入之后，被「报告来源没有登记」判成 {@code HOST_LOADER_UNRESOLVED}——
     * 拒绝路径变成了新的崩溃点。这条用例把顺序钉住：拒绝发生在装配开头，报告照样在。
     */
    @Test
    void refusedAssemblyStillHasAReportSource() {
        LoadReportHandle.reset();
        HostLauncher.LaunchRefused refused = assertThrows(HostLauncher.LaunchRefused.class,
                () -> HostLauncher.launch(
                        List.of("--version", "1.20.1"),
                        Path.of("does-not-exist-client.jar"),
                        null,
                        List.of(),
                        List.of(),
                        line -> { }));
        assertEquals("MAPPINGS_ABSENT", refused.code());

        dev.unimute.failure.LoadReport report = LoadReportHandle.current()
                .orElseThrow(() -> new AssertionError("装配期拒绝后报告来源必须已登记，否则拒绝路径自己会崩"));
        assertTrue(report.artifacts().isEmpty(),
                "还没装配出任何制品时，报告里就该是零件——那是事实，不是缺省值");
        LoadReportHandle.reset();
    }

    @Test
    void loaderItselfGuardsAgainstNullPaths() {
        IllegalArgumentException missingMappings = assertThrows(IllegalArgumentException.class,
                () -> IntermediaryNames.load(null, Path.of("client.jar")),
                "直调时也不许抛裸 NPE");
        assertTrue(missingMappings.getMessage().contains("映射表"), missingMappings.getMessage());

        IllegalArgumentException missingJar = assertThrows(IllegalArgumentException.class,
                () -> IntermediaryNames.load(Path.of("mappings.tiny"), null));
        assertTrue(missingJar.getMessage().contains("原版 jar"), missingJar.getMessage());
    }
}
