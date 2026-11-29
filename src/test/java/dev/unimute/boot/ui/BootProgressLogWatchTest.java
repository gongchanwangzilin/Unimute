package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 进度窗口只在「本次启动真的写了那一行」时才收，否则它会把上一次的日志当成这一次的证据。
 *
 * <p>踩过的形态：起跑时记下的偏移是**字节数**，比较时拿 **字符数** 去比，中文日志里字符数永远更小，
 * 于是每一轮都被判成「文件被重建」而从头读——上一轮留下的 {@code Backend library} 立刻命中，
 * 进度窗口在游戏窗口根本不存在的时候自称「MC 窗口已出现」。
 */
class BootProgressLogWatchTest {

    private static final String MARKER = "Backend library";

    @Test
    void staleLogIsNotEvidenceForThisLaunch(@TempDir Path directory) throws IOException {
        Path log = directory.resolve("latest.log");
        String stale = "[11:44:46] [Render thread/INFO]: Backend library: LWJGL version 3.3.1 build 7\n";
        Files.writeString(log, stale, StandardCharsets.UTF_8);

        assertFalse(BootProgress.logContainsSince(log, Files.size(log), MARKER),
                "偏移取当前大小 = 本次启动还没有新内容，上一次的 Backend library 不算证据");
    }

    @Test
    void chineseLogDoesNotShrinkTheOffsetBecauseBothSidesAreBytes(@TempDir Path directory) throws IOException {
        Path log = directory.resolve("latest.log");
        String stale = "[11:44:46] [Render thread/INFO]: 已渲染 Backend library 这一行是上一轮的\n";
        Files.writeString(log, stale, StandardCharsets.UTF_8);

        long bytes = Files.size(log);
        assertTrue(bytes > stale.length(), "这条日志的字节数本来就大于字符数（中文）");
        assertFalse(BootProgress.logContainsSince(log, bytes, MARKER),
                "字节偏移与字节长度比较，不会被中文字符数骗成「文件被重建」");
    }

    @Test
    void rebuiltLogIsReadFromTheHead(@TempDir Path directory) throws IOException {
        Path log = directory.resolve("latest.log");
        Files.writeString(log, "[12:38:00] [Render thread/INFO]: Backend library: LWJGL version 3.3.1 build 7\n",
                StandardCharsets.UTF_8);

        assertTrue(BootProgress.logContainsSince(log, 10_000L, MARKER),
                "文件比记下的偏移短 = 客户端重建了 latest.log，新内容全部属于本次启动");
    }

    @Test
    void appendsAfterTheOffsetAreSeen(@TempDir Path directory) throws IOException {
        Path log = directory.resolve("latest.log");
        String first = "[12:38:00] [Render thread/INFO]: Setting user: UnimuteDev\n";
        Files.writeString(log, first, StandardCharsets.UTF_8);
        long offset = Files.size(log);
        Files.writeString(log, first + "[12:38:01] [Render thread/INFO]: Backend library: LWJGL version 3.3.1\n",
                StandardCharsets.UTF_8);

        assertTrue(BootProgress.logContainsSince(log, offset, MARKER), "偏移之后新增的那一行要能看到");
    }
}
