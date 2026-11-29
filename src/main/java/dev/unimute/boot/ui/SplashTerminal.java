package dev.unimute.boot.ui;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * 启动窗口的终局政策：<b>任何终局都必须关窗</b>，失败的那两种还要让人看见。
 *
 * <p>分成独立一类而不是写在界面里，是因为这条规矩必须能被用例证明：上一版失败后窗口留在桌面上不消失，
 * 而进程退出码是 1——用户看到的是一个永远转圈的窗口。窗口本身的代码需要显示器，这条政策不需要。
 *
 * <p>三种终局：
 * <ul>
 *   <li><b>成功</b>：立刻关窗，把屏幕交给游戏（交棒）；</li>
 *   <li><b>带码拒绝 / 崩溃</b>：先显示一行「码 + 理由」，留够时间让人读到，再关；</li>
 *   <li><b>兜底</b>（用户关窗、JVM 退出、超时）：直接关，重复调用只关一次。</li>
 * </ul>
 */
final class SplashTerminal {

    /** 让失败那一行留在屏幕上的默认时长。 */
    static final long DEFAULT_HOLD_MILLIS = 3000L;

    /** 失败行里理由部分的最大长度：一行装得下，又不至于把整段栈搬到界面上。 */
    private static final int DETAIL_LIMIT = 160;

    /** 等待的实现：用例注入一个只记账不真睡的，生产用真睡。 */
    interface Waiter {
        void waitFor(long millis);
    }

    private final Consumer<String> show;
    private final Runnable dispose;
    private final Waiter waiter;
    private final long holdMillis;
    private final AtomicBoolean disposed = new AtomicBoolean();

    SplashTerminal(Consumer<String> show, Runnable dispose, Waiter waiter, long holdMillis) {
        this.show = show;
        this.dispose = dispose;
        this.waiter = waiter;
        this.holdMillis = holdMillis;
    }

    /** 生产形态：真睡，真关。 */
    static SplashTerminal of(Consumer<String> show, Runnable dispose) {
        return new SplashTerminal(show, dispose, SplashTerminal::sleep, DEFAULT_HOLD_MILLIS);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等失败提示的停留时间时被中断", interrupted);
        }
    }

    /** 成功：立刻交棒，不占用屏幕。 */
    void success() {
        disposeOnce();
    }

    /** 带码拒绝 / 崩溃：先显示，留够时间，再关。 */
    void failure(String line) {
        show.accept(line);
        waiter.waitFor(holdMillis);
        disposeOnce();
    }

    /** 兜底：用户关窗、JVM 退出、硬超时。 */
    void shutdown() {
        disposeOnce();
    }

    /** 关掉没有：用例与日志都用它判「到底关没关」。 */
    boolean isDisposed() {
        return disposed.get();
    }

    private void disposeOnce() {
        if (!disposed.compareAndSet(false, true)) {
            return;
        }
        dispose.run();
    }

    /**
     * 失败行：<b>一行</b>，带码与理由，不搬运栈。
     *
     * <p>栈在这里没有信息量——用户要的是「哪一步没成」，栈的位置在日志里。
     */
    static String failureLine(String kind, String code, String detail) {
        String flattened = detail == null ? "" : detail.replace('\n', ' ').replace('\r', ' ').strip();
        if (flattened.length() > DETAIL_LIMIT) {
            flattened = flattened.substring(0, DETAIL_LIMIT) + "…";
        }
        return kind + " " + code + " · " + flattened;
    }
}
