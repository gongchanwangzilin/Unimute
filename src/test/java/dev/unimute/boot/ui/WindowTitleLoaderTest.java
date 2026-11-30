package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 窗口标题取类的顺序：游戏线程的上下文加载器排第一。
 *
 * <p>实测（`create-24d233aa.log` 与 `create-selftest.log` 都一样）：`UNIMUTE_TITLE failed …
 * attempts=120 result=absent`，而同一次启动里宿主的 WindowBrand 已经打出
 * `window-title enforced brand=… via=net.minecraft.class_1041#method_4474`。**一句话说没设上，
 * 另一句话说设上了**——真因是我们从启动侧类加载器去找 `net.minecraft.client.Minecraft`，
 * 而那个类只在宿主的 HostClassLoader 里，它唯一的对外入口是游戏线程的 TCCL。
 *
 * <p>这条用例锁三件事：①顺序（游戏线程 TCCL → 本线程 TCCL → 本类加载器）；
 * ②找不到时把**试过哪三个**写进证据行（读者要能分清「游戏还没起来」和「我们拿错了加载器」）；
 * ③找不到就报找不不到，不许装作成功。
 */
class WindowTitleLoaderTest {

    private static URLClassLoader freshLoader(String name) throws Exception {
        return new URLClassLoader(name, new URL[0], ClassLoader.getSystemClassLoader().getParent());
    }

    @Test
    void gameThreadContextLoaderIsTriedFirst() throws Exception {
        URLClassLoader gameLoader = freshLoader("game-loader");
        Thread gameThread = new Thread(() -> { /* 只当 TCCL 的持有者 */ }, "fake-game-thread");
        gameThread.setContextClassLoader(gameLoader);

        PrintStream sink = new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
        WindowTitle.apply("Unimute 0.1.0-dev (1.20.1)", sink, false, gameThread);

        List<ClassLoader> candidates = WindowTitle.loaderCandidates();
        assertSame(gameLoader, candidates.get(0), "游戏线程的上下文加载器必须排第一，否则永远看不见游戏类");
        assertFalse(candidates.contains(WindowTitle.class.getClassLoader()),
                "启动侧自己的加载器不许进网格：通过它会二次初始化 MC 的静态块"
                        + "（LogUtils 的 SLF4J 服务发现就是这么炸的），实际 " + candidates);
    }

    @Test
    void failureNamesEveryLoaderItTried() throws Exception {
        Thread gameThread = new Thread(() -> { }, "fake-game-thread");
        gameThread.setContextClassLoader(freshLoader("game-loader"));

        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream sink = new PrintStream(captured, true, StandardCharsets.UTF_8);
        WindowTitle.apply("Unimute 0.1.0-dev (1.20.1)", sink, false, gameThread);
        String log = captured.toString(StandardCharsets.UTF_8);

        assertTrue(log.contains("尝试过:"), "证据行没写试过哪些名字 × 哪些加载器 —— 读的人分不清「游戏没起来」「名字错」「拿错了加载器」：" + log);
        assertTrue(log.contains("URLClassLoader"), "证据行没点名游戏线程那份加载器：" + log);
        assertTrue(log.contains("net.minecraft.client.Minecraft"), "证据行没点名 mojmap 名：" + log);
        assertTrue(log.contains("net.minecraft.class_310"), "证据行没点名 intermediary 名（运行时用的就是它）：" + log);
    }

    /** 仿 intermediary 命名的替身：**没有** getInstance，只有 method_1551。 */
    public static final class FakeClient {
        static final FakeClient INSTANCE = new FakeClient();
        int executeCalls;

        public static FakeClient method_1551() {
            return INSTANCE;
        }

        public FakeWindow method_22683() {
            return new FakeWindow();
        }

        public void execute(Runnable task) {
            executeCalls++;
            task.run();
        }
    }

    /** 同理：句柄只有 intermediary 的 method_4490。 */
    public static final class FakeWindow {
        public long method_4490() {
            return 42L;
        }
    }

    @Test
    void intermediaryMemberNamesAreCalledWhenMojmapNamesAreAbsent() {
        String className = FakeClient.class.getName();
        var instance = WindowTitle.invokeStaticAny(className, List.of("getInstance", "method_1551"));
        assertTrue(instance.isPresent(), "只有 intermediary 名的 method_1551 也应当被调到");
        assertSame(FakeClient.INSTANCE, instance.get(), "拿到的应当是那个单例");

        var window = WindowTitle.invokeAny(instance.get(), List.of("getWindow", "method_22683"));
        assertTrue(window.isPresent(), "只有 intermediary 名的 method_22683 也应当被调到");

        var handle = WindowTitle.invokeAny(window.get(), List.of("getHandle", "method_4490"));
        assertEquals(42L, handle.get(), "句柄应当由 method_4490 取到");
    }

    /**
     * 宿主加载器还没就绪时，**一次都不许碰游戏类**。
     *
     * <p>这一条是拿一场真实事故换来的：线程在就绪前解析到 MC 的类，触发 {@code LogUtils} 的静态初始化，
     * SLF4J 服务发现看到两份 provider 抛 {@code ServiceConfigurationError}，粘住的
     * {@code ExceptionInInitializerError} 让宿主加载器整条建不起来（{@code HOST_LOADER_UNRESOLVED}，
     * {@code atlas=0}）。所以这里的判据是「没摸」，不是「摸失败了」。
     */
    @Test
    void nothingIsTouchedBeforeTheHostLoaderIsReady() throws Exception {
        Thread gameThread = new Thread(() -> { }, "fake-game-thread");
        gameThread.setContextClassLoader(WindowTitle.class.getClassLoader());

        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream sink = new PrintStream(captured, true, StandardCharsets.UTF_8);
        int renamed = WindowTitle.apply("Unimute 0.1.0-dev (1.20.1)", sink, false, gameThread);
        String log = captured.toString(StandardCharsets.UTF_8);

        assertEquals(0, renamed, "没有宿主加载器时不可能改名成功");
        assertTrue(log.contains("宿主加载器尚未就绪"), "要说清是「还没就绪」，不是「类不存在」：" + log);
        assertFalse(log.contains("class_310"), "不许去碰游戏类（碰了就会二次初始化 MC 的静态块）：" + log);
        assertFalse(log.contains("getInstance"), "连成员名都不该出现在这一步：" + log);
    }

    @Test
    void bothNamespacesAreCandidates() {
        List<String> names = WindowTitle.clientMainCandidates();
        assertTrue(names.contains("net.minecraft.class_310"), "intermediary 主类名必须在候选里，实际 " + names);
        assertTrue(names.contains("net.minecraft.client.Minecraft"), "mojmap 主类名必须在候选里，实际 " + names);
        assertEquals("net.minecraft.class_310", names.get(0),
                "没有宿主指定的名字时，先试运行时真正在用的那个命名空间，实际 " + names);
    }

    @Test
    void hostProvidedNameComesFirst() {
        String previous = System.getProperty("unimute.gameMainClass");
        try {
            System.setProperty("unimute.gameMainClass", "com.example.HostClient");
            List<String> names = WindowTitle.clientMainCandidates();
            assertEquals("com.example.HostClient", names.get(0), "宿主给的名字必须排第一，实际 " + names);
        } finally {
            if (previous == null) {
                System.clearProperty("unimute.gameMainClass");
            } else {
                System.setProperty("unimute.gameMainClass", previous);
            }
        }
    }

    @Test
    void missingWindowIsNotReportedAsSuccess() throws Exception {
        Thread gameThread = new Thread(() -> { }, "fake-game-thread");
        gameThread.setContextClassLoader(freshLoader("game-loader"));

        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream sink = new PrintStream(captured, true, StandardCharsets.UTF_8);
        int renamed = WindowTitle.apply("Unimute 0.1.0-dev (1.20.1)", sink, false, gameThread);
        String log = captured.toString(StandardCharsets.UTF_8);

        assertEquals(0, renamed, "没有窗口时必须返回 0");
        assertTrue(log.contains("result=absent"), "没有窗口时摘要必须写 result=absent：" + log);
        assertTrue(log.contains("via-loader=") == false || renamed > 0, "没成功时不该写 via-loader：" + log);
    }
}
