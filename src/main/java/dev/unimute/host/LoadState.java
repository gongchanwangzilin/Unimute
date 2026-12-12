package dev.unimute.host;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 加载分支的进度状态：**单写者**（只有加载路径写），其它线程只读。
 *
 * <h2>为什么需要它</h2>
 *
 * <p>r28 真机里，车万女仆在解自己的默认资源包，二十秒没打日志就被判死——它没死，它在干活。
 * 我们当时唯一能看见的东西是「日志沉默」，于是把「安静」当成了「卡住」。这不是阈值调小了，
 * 是判据本身没有信息量：**日志沉默与死亡是两件事，只有加载分支自己知道它在干什么。**
 *
 * <p>所以加载分支把「走到哪一段、这一段细分成什么、做了多少件事」写在 {@code volatile long} 与
 * {@link AtomicLong} 里，监控分支（{@link HealthMonitor}）只读并据此判定死活。写入不加锁：
 * 读的一方要的只是「有没有在动」，不是一致性快照；为了一致性引入锁，等于让最不该阻塞的路径去等。
 *
 * <h2>什么算一次进度</h2>
 *
 * <p>类定义数、资源读取数、注册项数——任何一件「做完了一件具体的事」就调一次 {@link #progress()}。
 * 不按时间打点（时间自己会走，那不是进度），也不按日志打点（安静地干活正是要支持的情形）。
 */
public final class LoadState {

    private static final AtomicLong PROGRESS = new AtomicLong();

    private static final long STARTED_AT_NANOS = System.nanoTime();

    private static volatile String stage = "boot:args";

    private static volatile String phase = "";

    private static volatile long lastProgressNanos = STARTED_AT_NANOS;

    private LoadState() {}

    /**
     * 进入一个阶段。
     *
     * <p>换段本身就是一次进度：否则「刚进入下一段、还没干活」会被上一段的静默时长一并算进去。
     */
    public static void stage(String nextStage, String nextPhase) {
        stage = nextStage == null || nextStage.isBlank() ? "unknown" : nextStage;
        phase = nextPhase == null ? "" : nextPhase;
        progress();
    }

    /** 阶段内细分（例如 {@code mod:mod-ctor/unpack}）。它不单独算一次进度，调用方要在真的动了时调 {@link #progress()}。 */
    public static void phase(String nextPhase) {
        phase = nextPhase == null ? "" : nextPhase;
    }

    /** 做完了一件具体的事：类定义、资源读取、注册项写入，任何一件都算。 */
    public static void progress() {
        PROGRESS.incrementAndGet();
        lastProgressNanos = System.nanoTime();
    }

    public static long progressCount() {
        return PROGRESS.get();
    }

    public static String stage() {
        return stage;
    }

    public static String phase() {
        return phase;
    }

    public static long lastProgressNanos() {
        return lastProgressNanos;
    }

    public static long startedAtNanos() {
        return STARTED_AT_NANOS;
    }

    /**
     * 把进度归零：**只给用例用**。
     *
     * <p>为什么要它：监控的判据是「两次采样之间有没有动」，而静态状态会跨用例累积；不重置时第二个用例
     * 会继承第一个用例的计数，「不动」这一档就永远测不到。
     */
    static void resetForTests() {
        PROGRESS.set(0L);
        stage = "boot:args";
        phase = "";
        lastProgressNanos = System.nanoTime();
    }
}
