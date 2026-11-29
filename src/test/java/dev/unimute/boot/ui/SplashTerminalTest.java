package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 窗口的终局：任何终局都要关窗，失败的两种要让人读到码与理由。
 *
 * <p>这条是用户当场提出的缺陷：带码拒绝之后窗口留在桌面上不消失，而进程退出码是 1——
 * 用户看到的是一个永远转圈的窗口。所以这一组用例的每一条都对着一个具体后果。
 */
class SplashTerminalTest {

    /** 只记账、不真睡：用例不该为了验证「留 3 秒」真的等 3 秒。 */
    private static final class Recorder implements SplashTerminal.Waiter {
        private final List<Long> waits = new ArrayList<>();

        @Override
        public void waitFor(long millis) {
            waits.add(millis);
        }
    }

    @Test
    void successHandsOverImmediately() {
        List<String> showed = new ArrayList<>();
        List<String> disposed = new ArrayList<>();
        Recorder waiter = new Recorder();
        SplashTerminal terminal = new SplashTerminal(showed::add, () -> disposed.add("dispose"), waiter, 3000L);

        terminal.success();

        assertEquals(List.of("dispose"), disposed, "成功要立刻关窗交棒");
        assertTrue(showed.isEmpty(), "成功不弹任何失败行");
        assertTrue(waiter.waits.isEmpty(), "成功不该停留");
        assertTrue(terminal.isDisposed());
    }

    @Test
    void refusalShowsTheLineHoldsAndThenDisposes() {
        List<String> events = new ArrayList<>();
        Recorder waiter = new Recorder();
        SplashTerminal terminal = new SplashTerminal(
                line -> events.add("show:" + line), () -> events.add("dispose"), waiter, 3000L);

        terminal.failure("启动被拒绝 GAME_MAIN_THREW · VerifyError");

        assertEquals(List.of("show:启动被拒绝 GAME_MAIN_THREW · VerifyError", "dispose"), events,
                "先显示、后关窗（顺序反了用户什么都看不到）");
        assertEquals(List.of(3000L), waiter.waits, "停够时间再关");
        assertTrue(terminal.isDisposed());
    }

    @Test
    void crashUsesTheSameShape() {
        List<String> events = new ArrayList<>();
        SplashTerminal terminal = new SplashTerminal(
                line -> events.add("show:" + line), () -> events.add("dispose"), new Recorder(), 3000L);

        terminal.failure("加载器崩溃 HOST_LOADER_UNRESOLVED · SecurityException");

        assertEquals(2, events.size(), events.toString());
        assertTrue(events.get(0).startsWith("show:加载器崩溃"), events.get(0));
        assertEquals("dispose", events.get(1));
    }

    @Test
    void everyTerminalPathDisposesOnlyOnce() {
        List<String> disposed = new ArrayList<>();
        SplashTerminal terminal = new SplashTerminal(line -> { }, () -> disposed.add("dispose"), new Recorder(), 0L);

        terminal.failure("x");
        terminal.success();
        terminal.shutdown();
        terminal.shutdown();

        assertEquals(List.of("dispose"), disposed, "四条终局路径叠加也只能销毁一次");
        assertTrue(terminal.isDisposed());
    }

    @Test
    void shutdownAloneDisposesTheFrame() {
        List<String> disposed = new ArrayList<>();
        SplashTerminal terminal = new SplashTerminal(line -> { }, () -> disposed.add("dispose"), new Recorder(), 3000L);

        terminal.shutdown();

        assertEquals(List.of("dispose"), disposed, "用户关窗 / JVM 退出 / 硬超时走的都是这条");
        assertTrue(terminal.isDisposed());
    }

    @Test
    void failureLineIsOneLineWithCodeAndTruncatedDetail() {
        String stacked = "GAME_MAIN_THREW: java.lang.VerifyError\nException Details:\n  Location:\n"
                + "    net/minecraft/class_2244.method_30836 @31: aaload\n".repeat(6);

        String line = SplashTerminal.failureLine("加载器崩溃", "GAME_MAIN_THREW", stacked);

        assertFalse(line.contains("\n"), "界面上只放一行，不搬运栈: " + line);
        assertTrue(line.contains("GAME_MAIN_THREW"), line);
        assertTrue(line.startsWith("加载器崩溃 GAME_MAIN_THREW · "), line);
        assertTrue(line.length() < 200, "截断到一行装得下: " + line.length());
    }
}
