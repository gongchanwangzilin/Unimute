package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * 加载器进程必须能自己走到终点：**进程里有非守护线程时也一样**。
 *
 * <p>真实事故：一次 `-Xmx800m` 的 {@code OutOfMemoryError} 打出 {@code Exception in thread "main"}
 * 之后，进程又挂了近 15 分钟；另一个同形态的进程挂了 10 小时、吃 1.3 GB，把机器页面文件吃到边缘，
 * 间接让三条线程的编译一起 OOM。机制是「没有任何一处调 {@code System.exit}，而一个非守护线程就能
 * 让 JVM 不退」。
 *
 * <p>所以这条用例验的是**机制本身**，不是「某种 OOM 恰好复现」：子进程先起一个空转的非守护线程，
 * 再走 {@link LoaderMain#main} 的出口。出口若是 {@code System.exit}（带 {@code finally}），进程立刻退；
 * 出口若被异常绕过，这个非守护线程会让它永远活着——那正是我们要它变红的那一刻。
 *
 * <p>判据：从子进程启动到退出 ≤ 10 秒，且退出码就是 {@code LoaderMain} 判的那个（参数错 = 2）。
 * 失败消息里带上「实际等了多久」，让下次真挂住时红消息本身就是诊断。
 */
class ProcessExitWithinSecondsTest {

    /** 子进程上限：超过即判失败，并在消息里写明超了多久。 */
    private static final long LIMIT_SECONDS = 10;

    @Test
    void theLoaderProcessExitsEvenWithANonDaemonThreadAlive() throws IOException, InterruptedException {
        ProcessBuilder builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                Probe.class.getName());
        builder.redirectErrorStream(true);
        long started = System.nanoTime();
        Process process = builder.start();
        String output;
        try (var stream = process.getInputStream()) {
            output = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        boolean exited = process.waitFor(LIMIT_SECONDS, TimeUnit.SECONDS);
        long waitedMillis = (System.nanoTime() - started) / 1_000_000;
        if (!exited) {
            process.destroyForcibly();
            assertTrue(false, "加载器进程没有自己退出：等了 " + waitedMillis + " ms（上限 " + LIMIT_SECONDS
                    + "000 ms），说明出口被绕过了，而进程里还有非守护线程。子进程输出：\n" + output);
        }
        assertEquals(LoaderMain.EXIT_USAGE, process.exitValue(),
                "参数错应当走到 exit(2)；实际 " + process.exitValue() + "，输出：\n" + output);
    }

    /** 子进程入口：先起非守护线程，再走加载器的出口。 */
    public static final class Probe {

        private Probe() {}

        public static void main(String[] args) {
            Thread busy = new Thread(() -> {
                while (true) {
                    try {
                        Thread.sleep(1000L);
                    } catch (InterruptedException interrupted) {
                        return;
                    }
                }
            }, "probe-non-daemon");
            busy.setDaemon(false);
            busy.start();
            // 一个不存在的旗标：走到参数错那条出口，退出码 2。这里验的是「出口一定被执行」，
            // 不是「某个旗标的作用」。
            LoaderMain.main(new String[] {"--definitely-not-a-flag"});
        }
    }
}
