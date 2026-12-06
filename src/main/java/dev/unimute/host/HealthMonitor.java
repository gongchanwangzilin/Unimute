package dev.unimute.host;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 健康监控分支：独立守护线程，每 500 ms 读一次 {@link LoadState} 并给出结论。
 *
 * <h2>判据（双分支：加载分支报进度，监控分支报状态，看门狗只执行结论）</h2>
 *
 * <ul>
 *   <li>{@code progressDelta > 0} → {@link Verdict#ALIVE}（在动，清零静默时钟）；</li>
 *   <li>{@code progressDelta == 0} 且本进程 CPU 高于阈值 → {@link Verdict#BUSY}（没报进度但还在算）；</li>
 *   <li>两者都没有 → {@link Verdict#BLOCKED}（从这一刻起累计 {@code blockedFor}）。</li>
 * </ul>
 *
 * <p>为什么要三档而不是两档：{@code BUSY} 与 {@code ALIVE} 对看门狗是同一个处置（不许杀），
 * 但对读日志的人是两种事实——「模组在自己干活、只是不说话」与「我们在推进」。混成一档，
 * 下次再出 r28 那种事，日志仍然说不清是「慢」还是「死」。
 *
 * <h2>监控自己挂了要明说</h2>
 *
 * <p>这条线程一旦死掉，{@link #isDegraded()} 变真并打一行 {@code health degraded reason=…}，
 * 看门狗退回「只看日志沉默」的旧口径。**不许静默变成没人看**：那会把「有人盯着」变成一句空话。
 */
public final class HealthMonitor {

    /** 一次采样的结论：给看门狗读，也给日志与人读。 */
    public enum Verdict {
        ALIVE,
        BUSY,
        BLOCKED
    }

    /**
     * 一次采样的全部事实。
     *
     * @param progressDelta 距上次采样的进度增量（单调计数之差）
     * @param cpuPercent    本进程 CPU 占用百分比；平台不提供时为 {@code -1}
     * @param blockedForMillis 连续「没进度且 CPU 低」的时长；不是 {@code BLOCKED} 时为 0
     */
    public record Sample(String stage, String phase, long progressDelta, int cpuPercent, Verdict verdict,
            long blockedForMillis) {

        /** 日志/证据行：字段顺序固定，读的人与脚本都按位置取值。 */
        public String line() {
            return "health tick stage=" + stage + " phase=" + (phase.isEmpty() ? "-" : phase)
                    + " progress=" + progressDelta
                    + " cpu=" + (cpuPercent < 0 ? "unknown" : cpuPercent + "%")
                    + " verdict=" + verdict
                    + " blockedFor=" + (blockedForMillis / 1000L) + "s";
        }
    }

    static final long SAMPLE_MILLIS = 500L;

    static final long PRINT_MILLIS = 5_000L;

    /** 低于这个 CPU 占用就不算「在算」：阈值取 5%，与「空转」区分得开。 */
    static final int CPU_BUSY_PERCENT = 5;

    private static final OperatingSystemMXBean OS_BEAN = ManagementFactory.getOperatingSystemMXBean();

    private static final AtomicBoolean STARTED = new AtomicBoolean();

    private static final AtomicLong BLOCKED_SINCE_NANOS = new AtomicLong(-1L);

    private static volatile long lastSeenProgress;

    private static volatile Sample latest = new Sample("boot:args", "", 0L, -1, Verdict.ALIVE, 0L);

    private static final AtomicBoolean CPU_UNAVAILABLE_REPORTED = new AtomicBoolean();

    private static volatile boolean degraded;

    private static volatile String degradedReason = "";

    private HealthMonitor() {}

    /**
     * 起监控线程（幂等）。起不来不是致命：{@link #isDegraded()} 会变真，看门狗退回旧口径并打一行。
     */
    public static void start() {
        if (!STARTED.compareAndSet(false, true)) {
            return;
        }
        lastSeenProgress = LoadState.progressCount();
        Thread monitor = new Thread(HealthMonitor::loop, "unimute-health-monitor");
        monitor.setDaemon(true);
        try {
            monitor.start();
        } catch (RuntimeException unstartable) {
            reportDefect("monitor-unstartable", "监控线程起不来：" + unstartable);
            degrade("monitor-unstartable: " + unstartable);
        }
    }

    /**
     * 一次判定：**纯函数**（除了动 {@link LoadState} 的读与自己的阻塞起点），用例直接驱动它。
     *
     * @param nowNanos   调用方的时钟（用例可给假时钟，这样「二十年不打印但一直在动」能在毫秒内测完）
     * @param cpuPercent 本进程 CPU 占用；{@code -1} 表示平台不提供
     */
    static Sample sampleOnce(long nowNanos, int cpuPercent) {
        long progress = LoadState.progressCount();
        long delta = progress - lastSeenProgress;
        lastSeenProgress = progress;

        Verdict verdict;
        if (delta > 0) {
            verdict = Verdict.ALIVE;
            BLOCKED_SINCE_NANOS.set(-1L);
        } else if (cpuPercent < 0 || cpuPercent >= CPU_BUSY_PERCENT) {
            // 拿不到 CPU 时按「在算」处理：宁可晚杀，也不许把「我们看不见」当成「它死了」。
            verdict = Verdict.BUSY;
            BLOCKED_SINCE_NANOS.set(-1L);
        } else {
            verdict = Verdict.BLOCKED;
            BLOCKED_SINCE_NANOS.compareAndSet(-1L, nowNanos);
        }
        long blockedFor = verdict == Verdict.BLOCKED
                ? Math.max(0L, (nowNanos - BLOCKED_SINCE_NANOS.get()) / 1_000_000L)
                : 0L;
        Sample sample = new Sample(LoadState.stage(), LoadState.phase(), delta, cpuPercent, verdict, blockedFor);
        latest = sample;
        return sample;
    }

    /** 当前是否被判定为卡住。看门狗只读这一个值。 */
    public static boolean isBlocked() {
        return latest.verdict() == Verdict.BLOCKED;
    }

    /** 卡住多久了（毫秒）：预算比的是它，不是「离上次日志多久」。 */
    public static long blockedForMillis() {
        return latest.blockedForMillis();
    }

    /** 判它卡住的依据（人读的一句话）：进 kill 行，日志里才有人能复核这个决定。 */
    public static String blockedReason() {
        Sample sample = latest;
        return "progress=0 cpu=" + (sample.cpuPercent() < 0 ? "unknown" : sample.cpuPercent() + "%")
                + " threshold=" + CPU_BUSY_PERCENT + "% stage=" + sample.stage()
                + " phase=" + (sample.phase().isEmpty() ? "-" : sample.phase());
    }

    /** 监控分支自己是否已经不可用（挂了/起不来）。真时看门狗退回旧口径，并明说。 */
    public static boolean isDegraded() {
        return degraded;
    }

    public static String degradedReason() {
        return degradedReason;
    }

    /** 最近一次采样（诊断与用例读）。 */
    public static Sample latest() {
        return latest;
    }

    private static void loop() {
        long lastPrintedNanos = 0L;
        Verdict lastVerdict = null;
        try {
            while (true) {
                Thread.sleep(SAMPLE_MILLIS);
                long now = System.nanoTime();
                Sample sample = sampleOnce(now, processCpuPercent());
                boolean changed = sample.verdict() != lastVerdict;
                if (changed || now - lastPrintedNanos >= PRINT_MILLIS * 1_000_000L) {
                    System.out.println(sample.line());
                    lastPrintedNanos = now;
                    lastVerdict = sample.verdict();
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            reportDefect("monitor-interrupted", "监控线程被打断，此后只按日志沉默判 idle");
            degrade("monitor-interrupted");
        } catch (RuntimeException died) {
            reportDefect("monitor-died", "监控线程异常终止：" + died);
            degrade("monitor-died: " + died);
        }
    }

    private static void degrade(String reason) {
        if (degraded) {
            return;
        }
        degraded = true;
        degradedReason = reason;
        System.out.println("health degraded reason=" + reason + " fallback=log-silence");
    }

    /**
     * 取 {@code getProcessCpuLoad} 的方法句柄：**从公开接口上取，不从实现类上取**。
     *
     * <p>真机 r29 的每一条 tick 都是 {@code cpu=unknown}，根因就在这里：{@code OS_BEAN.getClass()} 是
     * {@code sun.management.OperatingSystemImpl}，那个类不是 public，`getMethod` 拿到的句柄 `invoke` 时抛
     * {@code IllegalAccessException}——每一次都抛，于是「CPU 那一档判据」从上线起到那天一次都没生效过。
     * 而 {@code com.sun.management.OperatingSystemMXBean} 是 {@code jdk.management} 导出的公开接口，
     * 从它上面取方法就没有可访问性问题。仍然走反射而不是 import：{@code --release} 编译在别的 JDK 上会炸。
     */
    private static Method processCpuLoadMethod() {
        try {
            Class<?> api = Class.forName("com.sun.management.OperatingSystemMXBean");
            if (OS_BEAN == null || !api.isInstance(OS_BEAN)) {
                reportDefect("cpu-api-absent", "本 JVM 的 OperatingSystemMXBean 不是 " + api.getName()
                        + "；CPU 那一档判据不可用，只按进度判，判据行写 cpu=unknown");
                return null;
            }
            return api.getMethod("getProcessCpuLoad");
        } catch (ClassNotFoundException | NoSuchMethodException unavailable) {
            reportDefect("cpu-api-unavailable", unavailable
                    + "；CPU 那一档判据不可用，只按进度判，判据行写 cpu=unknown");
            return null;
        }
    }

    /** 一次解析、每次用：每 500 ms 反射查一次方法只会把判据拖慢，不带来任何正确性。 */
    private static final Method PROCESS_CPU_LOAD = processCpuLoadMethod();

    /** 本进程 CPU 占用百分比；平台不提供时 {@code -1}（调用方按「在算」处理，见 {@link #sampleOnce}）。 */
    static int processCpuPercent() {
        Method method = PROCESS_CPU_LOAD;
        if (method == null) {
            return -1;
        }
        try {
            Object raw = method.invoke(OS_BEAN);
            if (raw instanceof Double load && load >= 0.0D) {
                return (int) Math.round(load * 100.0D);
            }
            if (CPU_UNAVAILABLE_REPORTED.compareAndSet(false, true)) {
                reportDefect("cpu-sample-pending", "getProcessCpuLoad 返回 " + raw
                        + "（平台不提供，或两次采样之间还不够一次间隔）；此后「有没有在算」只按进度判，判据行写 cpu=unknown");
            }
            return -1;
        } catch (ReflectiveOperationException unavailable) {
            if (CPU_UNAVAILABLE_REPORTED.compareAndSet(false, true)) {
                reportDefect("cpu-sample-failed", unavailable + "；此后「有没有在算」只按进度判，判据行写 cpu=unknown");
            }
            return -1;
        }
    }

    /**
     * 失败汇（SC002 认可的名字）：这一层自己的缺陷不许静默吞掉。
     *
     * <p>为什么必须有这个名字而不是随手打一行：闸门只认「抛出」与「调用拒绝汇名方法」，
     * 随手 catch 后返回兜底值正是它禁止的形态——监控线程自己也不例外。
     */
    static void reportDefect(String reason, String detail) {
        System.out.println("HEALTH_DEFECT reason=" + reason + " detail=" + detail);
    }

    /**
     * 用例用：把「已见进度」对齐到当前值。
     *
     * <p>为什么需要：{@link LoadState#stage} 自己会记一次进度（换段就是一次进度），用例在布置完阶段之后
     * 再采样，第一帧会把那次换段当成「在动」，于是 CPU 抢占的那两档用例第一帧永远是 ALIVE。
     * 对齐基线之后，用例测的才是它想测的那一档。
     */
    static void primeSeenProgressForTests() {
        lastSeenProgress = LoadState.progressCount();
    }

    /** 用例把静态状态归零（监控是单例，静态状态会跨用例累积）。 */
    static void resetForTests() {
        LoadState.resetForTests();
        lastSeenProgress = LoadState.progressCount();
        BLOCKED_SINCE_NANOS.set(-1L);
        latest = new Sample(LoadState.stage(), LoadState.phase(), 0L, -1, Verdict.ALIVE, 0L);
        degraded = false;
        degradedReason = "";
    }

}
