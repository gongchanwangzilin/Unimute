package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/**
 * 标题线程的总闸：**游戏主循环开始之前一次都不许碰 MC 的类**。
 *
 * <p>这条判据不是「摸失败了」而是「没摸」——{@code com.mojang.logging.LogUtils} 的静态块一失败就粘死，
 * 之后宿主加载器里任何用到它的路径全废（{@code NoClassDefFoundError … HOST_LOADER_UNRESOLVED}，{@code atlas=0}）。
 * 兜住异常救不了一个已经失败的类初始化，所以顺序只能是「先让加载器活下来」。
 */
class WindowTitleMainLoopGateTest {

    private static final String BRAND = "Unimute 0.1.0-dev (1.20.1)";

    private static String awaitContains(ByteArrayOutputStream buffer, String needle, long millis)
            throws InterruptedException {
        long deadline = System.currentTimeMillis() + millis;
        while (System.currentTimeMillis() < deadline) {
            String text = buffer.toString(StandardCharsets.UTF_8);
            if (text.contains(needle)) {
                return text;
            }
            Thread.sleep(20L);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    @Test
    void nothingIsTouchedUntilTheMainLoopStarts() throws Exception {
        WindowTitle.resetMainLoopGateForTest();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream sink = new PrintStream(captured, true, StandardCharsets.UTF_8);

        Thread watcher = new Thread(() -> WindowTitle.run(BRAND, sink, Thread.currentThread()), "gate-test");
        watcher.setDaemon(true);
        watcher.start();

        String before = awaitContains(captured, WindowTitle.MAIN_LOOP_WAIT_LINE, 5_000L);
        assertTrue(before.contains("UNIMUTE_TITLE pending why=" + WindowTitle.MAIN_LOOP_WAIT_LINE),
                "信号之前唯一允许的那一行没打出来：" + before);
        assertFalse(WindowTitle.mainLoopGateOpen(), "门闩不该在没人给信号时自己开");
        assertFalse(before.contains("class_310"), "信号之前摸了游戏类（intermediary 名）：" + before);
        assertFalse(before.contains("getInstance"), "信号之前摸了游戏成员名：" + before);
        assertFalse(before.contains("UNIMUTE_TITLE failed"),
                "信号之前发生了尝试——这正是 LogUtils 中毒的来源：" + before);

        WindowTitle.mainLoopStarted("test:合成信号");

        String after = awaitContains(captured, "UNIMUTE_TITLE failed", 10_000L);
        assertTrue(WindowTitle.mainLoopGateOpen(), "给了信号，门闩必须开");
        // 开门那行打在控制台（SINK_OUT），不进这条用例的 sink；凭据从这里核。
        assertEquals("test:合成信号", WindowTitle.mainLoopEvidence(), "开门要留凭据，说清凭什么开的");
        assertTrue(after.contains("UNIMUTE_TITLE failed"),
                "信号之后仍要真去试一次（这里没有游戏窗口，所以失败是正常结局）：" + after);
        watcher.interrupt();
    }

    @Test
    void theGateOpensOnlyOnce() {
        WindowTitle.resetMainLoopGateForTest();
        assertFalse(WindowTitle.mainLoopGateOpen());
        assertEquals("-", WindowTitle.mainLoopEvidence());

        WindowTitle.mainLoopStarted("first");
        WindowTitle.mainLoopStarted("second");

        assertTrue(WindowTitle.mainLoopGateOpen());
        assertEquals("first", WindowTitle.mainLoopEvidence(),
                "第二次信号只该是噪声，不许改写「凭什么开」这条凭据");
    }

    @Test
    void resetClosesTheGateAgain() {
        WindowTitle.mainLoopStarted("open-once");
        assertTrue(WindowTitle.mainLoopGateOpen());

        WindowTitle.resetMainLoopGateForTest();

        assertFalse(WindowTitle.mainLoopGateOpen(), "用例之间必须能把门闩关回去，否则第一条之后就再也测不了「信号之前」");
        assertEquals("-", WindowTitle.mainLoopEvidence());
    }
}
