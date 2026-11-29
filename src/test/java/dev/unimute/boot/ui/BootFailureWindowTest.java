package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 失败页「复制」按钮带走的四样：码、首帧、崩溃文件、报告。
 *
 * <p>为什么值得一条用例：这四样是用户反馈时唯一能把我们和日志对上的东西。少一样，
 * 对方就只能凭截图猜——而截图正好会把码和路径压丢。
 */
class BootFailureWindowTest {

    @Test
    void clipboardCarriesCodeFrameAndBothPaths() {
        BootFailure.Page page = new BootFailure.Page(
                "MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT",
                "加载器崩溃 MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT · 长理由",
                "java.lang.IllegalStateException: example\n    at a.B(C.java:1)",
                new BootFailure.Evidence(
                        new BootFailure.Written(Optional.of(java.nio.file.Path.of("C:/game/crash-reports/unimute-boot-1.txt")), ""),
                        new BootFailure.Written(Optional.of(java.nio.file.Path.of("C:/game/unimute-report.json")), "")));

        String copied = BootFailureWindow.clipboardText(page, SplashText.forGlyphs(false));

        assertTrue(copied.contains("code: MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT"), copied);
        assertTrue(copied.contains("at a.B(C.java:1)"), "首帧必须在内（用户要靠它定位到第一行）: " + copied);
        assertTrue(copied.contains("unimute-boot-1.txt"), "崩溃文件路径必须在内: " + copied);
        assertTrue(copied.contains("unimute-report.json"), "报告路径必须在内: " + copied);
    }

    @Test
    void unwrittenEvidenceSaysSoInsteadOfShowingAPathThatDoesNotExist() {
        BootFailure.Page page = new BootFailure.Page("CODE", "结论", "首帧",
                new BootFailure.Evidence(
                        new BootFailure.Written(Optional.empty(), "磁盘只读"),
                        new BootFailure.Written(Optional.empty(), "磁盘只读")));
        String copied = BootFailureWindow.clipboardText(page, SplashText.forGlyphs(false));
        assertTrue(copied.contains("磁盘只读"),
                "没写成就要写原因，不许只留一个不存在的路径: " + copied);
    }
}
