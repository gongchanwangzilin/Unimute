package dev.unimute.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * SC008：同一个「记码 + 印一行」的失败汇只许有一个名字。
 *
 * <p>这条规则不是凭空立的，它在今天的三次真实事故上都会命中（形态完全一致：认可的汇是 {@code reportDefect}，
 * 重写的人凭记忆另起了 {@code reportFailure}）：
 *
 * <ol>
 *   <li>{@code ModsButton#fieldValue}——整体重写把汇带回直接 {@code println}；</li>
 *   <li>{@code SplashStatus}——新写的两处 catch 各自另起 {@code reportFailure}；</li>
 *   <li>{@code WindowBrand#applyGlfwTitle}——调了不存在的 {@code reportFailure}，编译直接不过。</li>
 * </ol>
 *
 * <p>所以这条用例要给两个方向：**该拒的拒了**（第二个名字命中），**该放的放了**（同形态但名字是认得的汇时不报）。
 * 只有一个方向的判据，通常是从没触发过的那个方向。
 */
class StaticCheckSecondSinkNameTest {

    @Test
    void secondSinkImplementationUnderAnotherNameIsReported(@TempDir Path directory) throws IOException {
        Path source = write(directory, "SecondSink.java", """
                package fx;

                final class SecondSink {
                    static final String DRAW_FAILED = "UI_SPLASH_STATUS_FAILED";

                    private static void reportFailure(Throwable failed) {
                        System.out.println(DRAW_FAILED + ": " + failed);
                    }
                }
                """);

        List<Finding> findings = StaticCheckRunner.check(List.of(source));

        assertTrue(
                findings.stream().anyMatch(finding -> finding.rule() == RuleId.SC008),
                () -> "第二个失败汇必须命中 SC008，实际: " + findings);
    }

    @Test
    void theOneRecognizedSinkNameIsNotReported(@TempDir Path directory) throws IOException {
        Path source = write(directory, "OneSink.java", """
                package fx;

                final class OneSink {
                    static final String DRAW_FAILED = "UI_SPLASH_STATUS_FAILED";

                    private static void reportDefect(Throwable failed) {
                        System.out.println(DRAW_FAILED + ": " + failed);
                    }
                }
                """);

        List<Finding> findings = StaticCheckRunner.check(List.of(source));

        // 两个判据必须分开问，混在「findings 为空」里就有一半永远问不出来：
        // 1. 认得的汇名（reportDefect）不得命中 SC008——这是这条用例的题目；
        // 2. 这份夹具确实另写了一份已登记码的字面量，SC009 必须命中——那是 CLS-030 的题目，
        //    它的命中不是误报，所以不许为了「一条不报」把它藏掉。
        assertEquals(
                List.of(),
                findings.stream().filter(finding -> finding.rule() == RuleId.SC008).toList(),
                "认得的汇名不得被自己的规则误报");
        assertEquals(
                1,
                findings.stream().filter(finding -> finding.rule() == RuleId.SC009).count(),
                () -> "夹具里那份 UI_SPLASH_STATUS_FAILED 的副本必须被 SC009 认出来，实际: " + findings);
    }

    @Test
    void aNormalMethodThatPrintsIsNotASink(@TempDir Path directory) throws IOException {
        Path source = write(directory, "Usage.java", """
                package fx;

                final class Usage {
                    static final String USAGE = "用法: unimute <jar>";

                    static void printUsage(boolean verbose) {
                        if (verbose) {
                            System.out.println(USAGE + " (verbose)");
                            return;
                        }
                        System.out.println(USAGE);
                    }
                }
                """);

        List<Finding> findings = StaticCheckRunner.check(List.of(source));

        assertEquals(List.of(), findings,
                "会分支的正常输出不是失败汇——第一版判据把 CLI 的 main/usage 全扫进来，噪声会废掉规则自己");
    }

    private static Path write(Path directory, String name, String source) throws IOException {
        Path file = directory.resolve(name);
        Files.writeString(file, source, StandardCharsets.UTF_8);
        return file;
    }
}
