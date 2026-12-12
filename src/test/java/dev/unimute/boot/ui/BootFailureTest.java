package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 启动前失败：<b>证据先落盘，人再看见</b>（XKX-18）。
 *
 * <p>这里验的是「落盘」那一半——窗口需要显示器，落盘不需要，而顺序恰恰是这条的全部内容：
 * 证明这两个文件在页面之前就有内容，才谈得上「用户看得见的结论有人能复核」。
 * 四条判据各自对着一个会让证据消失的写法：
 * <ol>
 *   <li>崩溃记录必须带码、明细与<b>完整栈</b>（只留一行结论，等于把排查入口删了）；</li>
 *   <li>装载报告宿主写过就一个字节都不动（一份报告只能有一个产出方）；</li>
 *   <li>结论必须是<b>一行</b>且带码（多行在窗口上会把首帧挤出可视区）；</li>
 *   <li>写不成不算成功：原因要带出来，而不是留一个指不到的路径。</li>
 * </ol>
 */
class BootFailureTest {

    private static Throwable thrownInHelper() {
        return broken();
    }

    private static RuntimeException broken() {
        return new IllegalStateException("主类第一帧就抛了");
    }

    @Test
    void crashRecordCarriesCodeDetailAndFullStack(@TempDir Path gameDirectory) throws IOException {
        Throwable original = thrownInHelper();

        BootFailure.Page page = BootFailure.page(BootFailure.Kind.CRASHED, "GAME_MAIN_THREW",
                "java.lang.VerifyError: Bad type on operand stack", original, gameDirectory);

        Path crash = page.evidence().crash().file().orElseThrow();
        String body = Files.readString(crash, StandardCharsets.UTF_8);
        assertEquals(gameDirectory.resolve("crash-reports"), crash.getParent());
        assertTrue(body.contains("GAME_MAIN_THREW"), body);
        assertTrue(body.contains("Bad type on operand stack"), body);
        assertTrue(body.contains("java.lang.IllegalStateException: 主类第一帧就抛了"), body);
        assertTrue(body.contains("BootFailureTest.broken"), body);
        assertTrue(body.contains("java: "), body);
    }

    @Test
    void reportIsWrittenWhenAbsentAndLeftAloneWhenPresent(@TempDir Path gameDirectory) throws IOException {
        Path report = gameDirectory.resolve(BootFailure.REPORT_FILE);
        assertFalse(Files.exists(report));

        BootFailure.Page page = BootFailure.page(BootFailure.Kind.REFUSED, "MAPPINGS_UNREADABLE",
                "映射文件读不到", null, gameDirectory);

        String written = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(written.contains("\"producer\":\"boot\""), written);
        assertTrue(written.contains("\"verdict\":\"REFUSED\""), written);
        assertTrue(written.contains("\"artifacts\":[]"), written);
        assertTrue(page.evidence().report().note().contains("最小报告"), page.evidence().report().note());

        String hostReport = "{\"artifacts\":[{\"name\":\"probe\",\"verdict\":\"FULLY_EFFECTIVE\"}]}";
        Files.writeString(report, hostReport, StandardCharsets.UTF_8);

        BootFailure.page(BootFailure.Kind.REFUSED, "MAPPINGS_UNREADABLE", "映射文件读不到", null, gameDirectory);

        assertEquals(hostReport, Files.readString(report, StandardCharsets.UTF_8));
    }

    @Test
    void conclusionStaysOnOneLineAndKeepsTheWholeReason(@TempDir Path gameDirectory) {
        String last = "最后一句也必须看得到";
        String detail = "第一行\n第二行\r\n第三行" + "很长的证据".repeat(80) + last;

        String conclusion = BootFailure.page(BootFailure.Kind.REFUSED, "HOST_JAR_UNRESOLVED", detail, null,
                gameDirectory).conclusion();

        assertFalse(conclusion.contains("\n"), conclusion);
        assertFalse(conclusion.contains("\r"), conclusion);
        assertTrue(conclusion.contains("HOST_JAR_UNRESOLVED"), conclusion);
        assertTrue(conclusion.endsWith(last), "结论把理由截掉了: " + conclusion);
    }

    @Test
    void firstFrameShowsAtMostThreeFramesOfTheOriginal() {
        String frame = BootFailure.firstFrame(thrownInHelper(), "明细");

        assertEquals(3, frame.chars().filter(character -> character == '\n').count(),
                "首帧是「异常一行 + 至多三帧」: " + frame);
        assertTrue(frame.startsWith("java.lang.IllegalStateException"), frame);
        assertTrue(frame.contains("BootFailureTest.broken"), frame);
    }

    @Test
    void firstFrameFallsBackToTheEvidenceTextWhenThereIsNoThrowable() {
        String frame = BootFailure.firstFrame(null, "java.lang.VerifyError: aaload\n第二行证据\n第三行证据\n第四行证据");

        assertTrue(frame.contains("VerifyError"), frame);
        assertFalse(frame.contains("第四行证据"), "超过三行的部分不该出现在首帧里: " + frame);
    }

    @Test
    void theThreeFailureShapesDoNotCollapseIntoOneCode() {
        assertEquals(dev.unimute.failure.CrashDiagnostic.CODE, BootFailure.codeOf(new NullPointerException("tiny")));
        assertEquals(dev.unimute.failure.CrashDiagnostic.CODE,
                BootFailure.codeOf(new IllegalStateException("状态机走到不可能的状态")));
        assertEquals(dev.unimute.host.HostLauncher.HOST_LOADER_UNRESOLVED,
                BootFailure.codeOf(new NoClassDefFoundError("org/objectweb/asm/ClassReader")));
        assertTrue(BootFailure.detailOf(new NullPointerException("tiny"), "hostJar=legacy.jar")
                .contains("加载器内部前提被破坏"), "成因要被说出来");
    }

    @Test
    void aPathThatIsNotOnDiskIsNeverShownAsIfItWere() {
        SplashText text = SplashText.forGlyphs(false);
        Path missing = Path.of("no-such-dir", "unimute-report.json");

        String shown = BootFailureWindow.describe(
                new BootFailure.Written(java.util.Optional.of(missing), ""), text);

        assertTrue(shown.startsWith(missing.toString()), shown);
        assertTrue(shown.contains("not generated yet"), "盘上没有的文件必须说出来: " + shown);
    }

    @Test
    void unwritableGameDirectoryIsReportedInsteadOfSwallowed(@TempDir Path temporary) throws IOException {
        Path notADirectory = temporary.resolve("game-dir-is-a-file");
        Files.writeString(notADirectory, "占位", StandardCharsets.UTF_8);

        BootFailure.Evidence evidence = BootFailure.write(notADirectory, "BOOT_ENTRY_DEFECT", "明细", null);

        assertTrue(evidence.crash().file().isEmpty());
        assertFalse(evidence.crash().note().isEmpty());
        assertTrue(evidence.crash().note().contains("崩溃记录写不出来"), evidence.crash().note());
        assertTrue(evidence.report().file().isEmpty());
    }
}
