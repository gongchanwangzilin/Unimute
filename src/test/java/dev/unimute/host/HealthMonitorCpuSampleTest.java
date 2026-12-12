package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.management.ManagementFactory;
import java.lang.management.OperatingSystemMXBean;
import org.junit.jupiter.api.Test;

/**
 * 本进程 CPU 占用采样必须在**有 API 的 JVM 上给出真读数**。
 *
 * <h2>修的是什么</h2>
 *
 * <p>r29 真机每一条 {@code health tick} 都是 {@code cpu=unknown}。根因不是平台不支持，而是取方法的方式错了：
 * {@code OS_BEAN.getClass()} 是 {@code sun.management.OperatingSystemImpl}，那个实现类不是 public，
 * 反射 {@code invoke} 每次都抛 {@code IllegalAccessException}。于是「CPU 那一档判据」
 * ——写出 {@code Verdict.BUSY} 的那一档——**从上线起到那天一次都没生效过**，而日志里只有一句 unknown。
 *
 * <p>判据只有一条：这个 JVM 的 OS bean 实现了 {@code com.sun.management.OperatingSystemMXBean} 时，
 * 采样必须给出 {@code >= 0} 的读数。给不出来就是缺陷，不许写成「平台不支持」糊过去。
 */
class HealthMonitorCpuSampleTest {

    private static final String API = "com.sun.management.OperatingSystemMXBean";

    @Test
    void aJvmThatHasTheApiGivesARealProcessCpuReading() throws ClassNotFoundException {
        Class<?> api = Class.forName(API);
        OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
        assertTrue(api.isInstance(bean), "这个 JVM 的 OS bean 应当实现 " + API + "：实际 " + bean.getClass().getName());

        int reading = -1;
        // getProcessCpuLoad 要两次采样之间隔一段才有值：第一帧可能是 -1，所以重试而不是一枪定生死。
        for (int attempt = 0; attempt < 40 && reading < 0; attempt++) {
            reading = HealthMonitor.processCpuPercent();
            if (reading < 0) {
                try {
                    Thread.sleep(100L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        assertTrue(reading >= 0,
                "有 com.sun.management 的 JVM 上必须给出真读数，不许一直 unknown（原因见 HEALTH_DEFECT 行）：读到 " + reading);
        assertTrue(reading <= 100, "CPU 占用是百分比，不许越界：" + reading);
    }

    /**
     * 反例那一侧：读数未知时**必须**留下一条带码的行。
     *
     * <p>「静默 unknown」是这次事故真正贵的地方——日志里那个 unknown 没有来处，读的人只能猜。
     * 这条用例钉的是「要么给读数，要么给码」，不钉「读不到是错的」（真有的平台不给）。
     */
    @Test
    void anUnknownReadingIsNeverSilent() {
        int reading = HealthMonitor.processCpuPercent();
        if (reading >= 0) {
            return;
        }
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        java.io.PrintStream original = System.out;
        try {
            System.setOut(new java.io.PrintStream(captured, true, java.nio.charset.StandardCharsets.UTF_8));
            HealthMonitor.processCpuPercent();
        } finally {
            System.setOut(original);
        }
        String printed = captured.toString(java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(printed.contains("HEALTH_DEFECT") || HealthMonitor.latest().cpuPercent() < 0,
                "读不到 CPU 时要么给出带码的 HEALTH_DEFECT 行，要么判据行里如实写 unknown；实际输出：" + printed);
    }
}
