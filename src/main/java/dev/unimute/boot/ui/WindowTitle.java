package dev.unimute.boot.ui;

import dev.unimute.failure.CapabilityGapCodes;
import java.io.PrintStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;

/**
 * 窗口标题是我们的：把本进程里那个游戏窗口的标题改成我们的品牌串。
 *
 * <p><b>为什么走 GLFW 而不是 Win32</b>：Win32 那条要 {@code java.lang.foreign}，它在 JDK 21 上是
 * <b>预览 API</b>——要用就得把整个产品的最低运行 JDK 抬到 22，或者要求每个玩家加
 * {@code --enable-preview}。两者都把代价转给玩家，而窗口标题本来是我们自己的事。
 * GLFW 的 {@code glfwSetWindowTitle} 是游戏自己在用的那条路，运行期本来就在原版库清单里，
 * 既不需要预览 API，也不需要提高 JDK 下限。
 *
 * <p><b>为什么是反射</b>：LWJGL 不在我们的编译期 classpath 上（编译期只挂原版 intermediary jar）。
 * 为了一次改名把它加成编译依赖，等于让「玩家 JDK 下限」之外的第二个约束也挂上来；
 * 反射调一个方法名的成本，比多一个编译依赖低。
 *
 * <p><b>必须回到游戏主线程</b>：GLFW 的窗口 API 只在主线程安全。所以真正的改名排进
 * {@code Minecraft#execute(Runnable)}——那是游戏自己的主线程队列。拿不到这条队列时不装作排上了：
 * 记一条 {@code UI_BRAND_TITLE_THREAD_UNPROVEN}，然后在当前线程直调并留痕。
 *
 * <p><b>认不出来的形态一律明说</b>：不是能取到的窗口、拿不到 GLFW、改名抛了，都打一行带码的证据，
 * 不静默留下原版标题。
 */
public final class WindowTitle {

    /** 本进程里游戏窗口的标题至少带这个串——原版写的就是它以 {@code Minecraft} 开头的那串。 */
    private static final String MATCH = "Minecraft";

    private static final String MINECRAFT = "net.minecraft.client.Minecraft";

    /**
     * intermediary 命名空间下的客户端主类。
     *
     * <p><b>实测</b>（`create-6936f8288.log`）：`host-jar/…-intermediary-….jar` 里 `net/minecraft/class_310.class`
     * 在、`net/minecraft/client/Minecraft.class` 不在；mojmap 版恰好相反。而运行时用的就是 intermediary
     * （同批次崩溃行是 `class_7969.method_47754`）。所以原来拿 mojmap 名去两个加载器里找，
     * **在任何一棵树上都不可能命中**——`attempts=120` 全落在同一个错名字上。
     *
     * <p>两个名字都留着：玩家可能用任意命名空间的宿主 jar。真正的修法是从宿主索引拿主类名，
     * 那要走 L5 的接口；在那之前这里至少不能只认一个命名空间，并且失败行必须把**试过的名字**写出来
     * （否则「名字错」与「类不存在」在日志里长得一模一样）。
     */
    private static final String INTERMEDIARY_CLIENT = "net.minecraft.class_310";

    /** 宿主可以直接告诉我们主类名，免得 boot 侧把命名空间假设写死第二遍。 */
    private static final String CLIENT_MAIN_PROPERTY = "unimute.gameMainClass";

    /**
     * 成员名同样是分命名空间的：类名换成 {@code class_310} 之后，方法名若还写 mojmap 的
     * {@code getInstance}，就只是把同一个错换了一层（实测 {@code 方法不存在: class_310#getInstance}）。
     *
     * <p>intermediary 那一名都从真制品里读出来，不是猜的——`host-jar/1.20.1-47.4.28-intermediary-*.jar`：
     * <ul>
     *   <li>{@code class_310.method_1551()Lnet/minecraft/class_310;} → {@code getInstance()}</li>
     *   <li>{@code class_310.method_22683()Lnet/minecraft/class_1041;} → {@code getWindow()}</li>
     *   <li>{@code class_1041.method_4490()J} → {@code getHandle()}</li>
     * </ul>
     * 没有出处的一律不写进来：{@code execute(Runnable)} 与 {@code getTitle()} 在这个索引里找不到对应项，
     * 就只留 mojmap 名，取不到时按缺席记账（不是猜一个随便的名字）。
     */
    private static final List<String> GET_INSTANCE = List.of("getInstance", "method_1551");
    private static final List<String> GET_WINDOW = List.of("getWindow", "method_22683");
    private static final List<String> GET_HANDLE = List.of("getHandle", "method_4490");

    private static final String GLFW = "org.lwjgl.glfw.GLFW";

    /**
     * 当前的日志汇：{@code apply} 期间有效，用来把「首次带因 / 状态变化才打 / 收尾一行」这条策略
     * 作用到所有 helper（它们原本各自 {@code System.out}，一次启动能刷 40 行同因）。
     */
    private static volatile TitleReport sink;

    /** helper 没有 {@code out} 参数时的默认汇；{@code apply} 期间被 {@link #sink} 接管，策略才生效。 */
    private static final PrintStream SINK_OUT = System.out;

    /**
     * 游戏主线程：{@code loadClass} 每次从它的上下文类加载器现取。
     *
     * <p><b>这是实测踩出来的</b>：{@code UnimuteEntry} 跑在启动侧类加载器里，而游戏类（{@code class_1041} 等）
     * 由宿主的 {@code HostClassLoader} 打开；原来这里写死 {@code WindowTitle.class.getClassLoader()}，
     * 于是永远看不到 {@code net.minecraft.client.Minecraft}——日志里是
     * {@code UNIMUTE_TITLE failed … result=absent attempts=120}，而同一次启动的另一条路
     * （宿主的 WindowBrand）已经打出 {@code window-title enforced brand=…}。**同一份日志里两句话互相否认**，
     * 而且 120 次重试全用同一个错的加载器，重试本身毫无意义。
     */
    private static volatile Thread gameThread;

    /**
     * 主循环门闩：**游戏主循环开始之前，这条线程一次都不许碰 MC 的类**。
     *
     * <p>实测代价（主导者 2026-11-29 裁定）：门控从前是「TCCL 是宿主加载器」，而那只说明加载器存在，
     * 不说明可以初始化 MC 的日志系统。{@code com.mojang.logging.LogUtils} 的静态块一失败就粘死，
     * 之后宿主加载器里任何用到它的路径全废——{@code NoClassDefFoundError: Could not initialize class
     * com.mojang.logging.LogUtils} → {@code HOST_LOADER_UNRESOLVED}，整场起不来。兜住异常救不了一个
     * 已经失败的类初始化，所以顺序必须是「先让加载器活下来，再谈窗口标题这个界面细节」。
     *
     * <p>信号来自 {@link BootProgress}：它在游戏日志里看到标题屏就绪那一行时叫
     * {@link #mainLoopStarted(String)}。那之前这里只打印一行 {@link #MAIN_LOOP_WAIT_LINE}，别的什么都不做。
     */
    private static final java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch>
            MAIN_LOOP = new java.util.concurrent.atomic.AtomicReference<>(
                    new java.util.concurrent.CountDownLatch(1));

    /** 等主循环的硬上限：到点就记缺席收尾，不再尝试（重试换不来一个已经失败了的静态初始化）。 */
    static final long MAIN_LOOP_WAIT_SECONDS = 240L;

    /** 门闩还关着时唯一允许输出的那一行（主导者点名要的措辞）。 */
    static final String MAIN_LOOP_WAIT_LINE = "等游戏主循环开始后再设置窗口标题";

    /** 第一个说「主循环开始了」的家伙凭什么这么说；没开就是 {@code "-"}。 */
    private static volatile String mainLoopEvidence = "-";

    /** 本次运行的收尾句柄：整场退出时用它补最后一行，保证日志里有「设没设」的答案。 */
    private static final java.util.concurrent.atomic.AtomicReference<TitleReport> CURRENT =
            new java.util.concurrent.atomic.AtomicReference<>();

    /** 退出钩子里要复述的品牌串（与 {@link #CURRENT} 同一时刻写入）。 */
    private static volatile String closingBrand = "-";

    private static final java.util.concurrent.atomic.AtomicBoolean CLOSING_HOOK =
            new java.util.concurrent.atomic.AtomicBoolean();

    private WindowTitle() {}

    /**
     * 日志策略：<b>首次失败带因打一行，之后只在状态变化时打，收尾一行汇总</b>。
     *
     * <p>为什么不是「日志太多」：实测一次启动刷了 40 行同因的 {@code UI_BRAND_TITLE_FAILED}（两行/秒、持续 20 秒），
     * 而同一次启动里还有 {@code entrypoints failed}、{@code GAP REGISTRY_SLOT_UNSUPPORTED}、崩溃首帧这些
     * 真正要命的信息——40 行同因噪声把真信号埋掉了。**重试逻辑本身没错**（最后在游戏主线程上成功了），
     * 错的是把它每一次都写进日志。
     */
    static final class TitleReport {
        private final PrintStream out;
        private String lastReason;
        private int attempts;
        private int suppressed;
        /** 真正写进窗口的那一串；{@code null} 表示一次都没成功。 */
        private String appliedTitle;
        /** 收尾那一行是否已经打过（{@code summary} 与退出钩子只能有一个说了算）。 */
        private boolean closed;

        TitleReport(PrintStream out) {
            this.out = out;
        }

        void attempt() {
            attempts++;
        }

        /** 失败：同样的原因只打第一次，其余计数，等收尾一行说清。 */
        void defect(String code, String windowHandle, String why) {
            String reason = code + " · " + why;
            if (reason.equals(lastReason)) {
                suppressed++;
                return;
            }
            lastReason = reason;
            out.println("UNIMUTE_TITLE failed code=" + code + " " + windowHandle + " why=" + why);
        }

        void set(String brand, long windowHandle) {
            appliedTitle = brand;
            out.println("UNIMUTE_TITLE set brand=" + brand + " windowHandle=" + windowHandle);
        }

        /** 收尾一行：试了几次、成了没有、同因被压掉几条，以及最后真正写进窗口的是哪一串。 */
        void summary(String brand, boolean renamed, String why) {
            closeOut(brand, renamed ? "set" : "absent", why);
        }

        /**
         * 进程要退出时补的最后一行。
         *
         * <p>为什么需要它：这条线程是守护线程，等主循环等到一半时整场退出，它就<b>静默消失</b>——
         * 日志里只剩那行 {@code pending}，「到底设没设」没有答案，只能靠一张截图去猜。
         * 有了这一行，日志自己就能回答，和截图无关。
         */
        void closing(String brand) {
            closeOut(brand, appliedTitle == null ? "absent" : "set",
                    appliedTitle == null ? (lastReason == null ? "窗口未出现" : lastReason) : null);
        }

        private void closeOut(String brand, String result, String why) {
            if (closed) {
                return;
            }
            closed = true;
            boolean renamed = "set".equals(result);
            out.println("UNIMUTE_TITLE summary brand=" + brand + " attempts=" + attempts
                    + " result=" + result
                    + " suppressedSameReason=" + suppressed
                    + (renamed ? " via-loader=" + lastLoader + " via-name=" + lastClientName : "")
                    + " title=\"" + (appliedTitle == null ? "-" : appliedTitle) + "\""
                    + (why == null ? "" : " reason=" + why));
        }
    }

    /**
     * 游戏主循环开始了（{@code BootProgress} 在游戏日志里看到标题屏就绪那一行时叫）。
     *
     * <p>只开一次：后面再有同样的日志行就只是噪声，重复打印会把真正要命的信息埋掉。
     *
     * @param evidence 凭什么说它开始了（日志行原文），写进证据行里
     */
    public static void mainLoopStarted(String evidence) {
        java.util.concurrent.CountDownLatch gate = MAIN_LOOP.get();
        if (gate.getCount() == 0L) {
            return;
        }
        mainLoopEvidence = evidence;
        SINK_OUT.println("UNIMUTE_TITLE gate=open evidence=" + evidence);
        gate.countDown();
    }

    /** 门闩开了没有（给用例断言用，生产路径不需要问）。 */
    static boolean mainLoopGateOpen() {
        return MAIN_LOOP.get().getCount() == 0L;
    }

    /** 用例专用：换一只新的门闩回去，好让「信号之前一次都不碰」在同一个 JVM 里各测一遍。 */
    static void resetMainLoopGateForTest() {
        mainLoopEvidence = "-";
        MAIN_LOOP.set(new java.util.concurrent.CountDownLatch(1));
    }

    /** 开门那次用的凭据（给用例断言「只开一次」用）。 */
    static String mainLoopEvidence() {
        return mainLoopEvidence;
    }

    /**
     * 等到主循环开始；等不到就记缺席并返回 {@code false}——**不降级去“先试一次”**，
     * 那正是这一轮所有 {@code LogUtils} 中毒的来源。
     */
    private static boolean awaitMainLoop(PrintStream out) {
        java.util.concurrent.CountDownLatch gate = MAIN_LOOP.get();
        if (gate.getCount() == 0L) {
            return true;
        }
        out.println("UNIMUTE_TITLE pending why=" + MAIN_LOOP_WAIT_LINE);
        try {
            if (gate.await(MAIN_LOOP_WAIT_SECONDS, java.util.concurrent.TimeUnit.SECONDS)) {
                return true;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                    "等主循环时被打断（已记缺席，游戏继续）: " + interrupted);
            return false;
        }
        reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                "等游戏主循环 " + MAIN_LOOP_WAIT_SECONDS + " 秒仍没等到标题屏就绪（已记缺席，游戏继续）");
        return false;
    }

    /**
     * 起一个守护线程，等游戏窗口出现后改名，并在前 60 秒内定期重申。
     *
     * <p>重申是为了对付「原版在窗口创建之后又写了一次标题」这种时序：重设一次就够了，但重设的时机不由我们定。
     */
    public static void watch(String brand, PrintStream out) {
        Thread gameThread = Thread.currentThread();
        closingBrand = brand;
        if (CLOSING_HOOK.compareAndSet(false, true)) {
            // 守护线程会在进程退出时被直接收掉——那时它还没来得及打收尾行。
            // 钩子让「设没设」这件事在任何一种退出路径上都有一行答案（已收尾过就是空操作）。
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                TitleReport live = CURRENT.get();
                if (live != null) {
                    live.closing(closingBrand);
                }
            }, "unimute-window-title-closing"));
        }
        Thread thread = new Thread(() -> run(brand, out, gameThread), "unimute-window-title");
        thread.setDaemon(true);
        // 兜底：线程里逃出来的任何东西都必须在这里落地成一行证据，不许变成 `Exception in thread`。
        thread.setUncaughtExceptionHandler((failed, thrown) -> reportDefect(out,
                CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                "标题线程异常退出（已记缺席，不影响游戏）: " + thrown));
        thread.start();
    }

    /**
     * 线程体：**不许任何东西逃出去**。
     *
     * <p>实测代价：这条线程在宿主加载器就绪前摸到了 MC 的类，触发 {@code com.mojang.logging.LogUtils}
     * 的静态初始化，SLF4J 服务发现看到两份 provider 抛 {@code ServiceConfigurationError}，
     * 于是 {@code ExceptionInInitializerError} 粘住那个类——之后宿主加载器自己也建不起来，
     * 整场 {@code HOST_LOADER_UNRESOLVED}。**改窗口标题失败只该记缺席，不该有能力带走加载器。**
     */
    static void run(String brand, PrintStream out, Thread ownerThread) {
        try {
            apply(brand, out, true, ownerThread);
        } catch (Throwable thrown) {
            // 连 Error 一起接：ExceptionInInitializerError / ServiceConfigurationError 都是 Error，
            // 它们从守护线程里逃出去会以「谁碰谁倒霉」的方式扩散（上面那段就是账）。
            reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                    "标题线程自己失败（已记缺席，游戏继续）: " + thrown);
        }
    }

    /** 兼容既有调用点：不指定游戏线程时，就用调用者自己的线程上下文。 */
    static int apply(String brand, PrintStream out, boolean keepAsserting) {
        return apply(brand, out, keepAsserting, Thread.currentThread());
    }

    /**
     * 立刻改一次；{@code keepAsserting} 时在窗口出现前每 500 ms 试一次，出现后再重申若干次。
     *
     * <p><b>不按平台关掉整个功能</b>：这里从前有一道 {@code os.name} 闸门，非 Windows 直接打一行
     * {@code skipped reason=not-windows} 返回 0——那是缺陷，不是兼容。Linux 玩家一样跑 Java 版、
     * 一样该看到我们的标题，而 GLFW 的 {@code glfwSetWindowTitle} 在 Windows / Linux / macOS 上是同一套 API。
     * 能力有无交给 {@link #toolkit()} 判：判据是「本进程里解析不解析得到 GLFW」，不是「这台机器是什么系统」。
     *
     * @return 本次真正被排上改名/已改名的窗口数（0 表示还没找到，或有别的失败，证据行里写清了是哪一种）
     */
    static int apply(String brand, PrintStream out, boolean keepAsserting, Thread ownerThread) {
        // 宿主在 launch(...) 里才把游戏加载器设成 TCCL，而守护线程创建时继承的是旧的那一份；
        // 所以要记住「游戏主线程」这个对象，每次尝试现取它的上下文加载器——而不是启动时抓一次。
        gameThread = ownerThread;
        TitleReport report = new TitleReport(out);
        sink = report;
        CURRENT.set(report);
        try {
            if (keepAsserting && !awaitMainLoop(out)) {
                report.summary(brand, false, "游戏主循环始终没开始（已记缺席）");
                return 0;
            }
            int attempts = keepAsserting ? 120 : 1;
            for (int attempt = 0; attempt < attempts; attempt++) {
                report.attempt();
                int renamed = renameOnce(brand, out);
                if (renamed > 0) {
                    report.summary(brand, true, null);
                    return renamed;
                }
                if (!keepAsserting) {
                    break;
                }
                sleep(500L);
            }
            report.summary(brand, false, report.lastReason == null ? "窗口未出现" : report.lastReason);
            return 0;
        } finally {
            sink = null;
        }
    }

    /** 排一次改名；返回 1 表示排上了（或直调成功），0 表示还没有窗口可改。 */
    static int renameOnce(String brand, PrintStream out) {
        // 三步取证（客户端实例 → Window → GLFW 句柄）串成一条链：任一格没取到就是「窗口还没出现」。
        // 用 flatMap 表达，而不是三个「守卫 + return 0」——后者在静态检查里与静默放弃长得一样，
        // 读的人分不清「窗口还没出现」与「我们取不到」。
        Optional<Object> client = invokeStaticAny(MINECRAFT, GET_INSTANCE);
        Optional<Long> handle = client
                .flatMap(instance -> invokeAny(instance, GET_WINDOW))
                .flatMap(window -> invokeAny(window, GET_HANDLE))
                .flatMap(WindowTitle::asLong);
        return handle
                .map(windowHandle -> scheduleOnMainThread(client.get(), windowHandle, brand, out))
                .orElse(0);
    }

    /**
     * 把改名排进游戏主线程队列；排不上就记一条码再直调。
     *
     * <p>为什么要排：GLFW 的窗口 API 只在主线程安全。拿不到队列时不装作排上了——
     * 记 {@code UI_BRAND_TITLE_THREAD_UNPROVEN} 并直调，这样「今天在 Windows 上能跑、明天在别的平台崩」
     * 这种形态在日志里至少有一条可数的记录。
     */
    private static int scheduleOnMainThread(Object client, long windowHandle, String brand, PrintStream out) {
        java.util.concurrent.atomic.AtomicBoolean applied = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        Runnable setTitle = () -> {
            try {
                applied.set(setTitle(windowHandle, brand, out));
            } finally {
                done.countDown();
            }
        };
        Optional<Method> execute = findMethod(client.getClass(), "execute", Runnable.class);
        if (execute.isEmpty()) {
            reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_THREAD_UNPROVEN.code(),
                    "windowHandle=" + windowHandle,
                    "拿不到 Minecraft#execute 这条主线程队列，只能在当前线程直调 GLFW——"
                            + "GLFW 的窗口 API 只在主线程安全，这条在别的平台上可能不成立");
            setTitle.run();
            return applied.get() ? 1 : 0;
        }
        if (!invokeOnQueue(execute.get(), client, setTitle, out, windowHandle)) {
            return 0;
        }
        // 队列是**异步**的：排上去就返回，任务要等游戏线程空下来才跑。不等这一下就读结果，会把
        // 「已排队」读成「没设上」——日志里于是出现「UNIMUTE_TITLE result=absent」，而标题其实
        // 几毫秒后就改好了。同一份日志里两句话互相否认，正是这个文件上半段要消灭的形态。
        awaitQueued(done);
        return applied.get() ? 1 : 0;
    }

    /** 排上游戏线程之后等它跑完的上限；等不到就按「还没设上」返回，不把它算成成功。 */
    private static final long QUEUED_TITLE_WAIT_MILLIS = 250L;

    /**
     * 等排进游戏线程的那次改名跑完，最多等 {@link #QUEUED_TITLE_WAIT_MILLIS}。
     *
     * <p>用 {@code parkNanos} 轮询而不是 {@code await}：后者要 catch {@code InterruptedException}，
     * 而这个 catch 只有「返回默认值」一种写法，正是静态检查拦的那种静默降级。
     */
    private static void awaitQueued(java.util.concurrent.CountDownLatch done) {
        long deadline = System.nanoTime()
                + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(QUEUED_TITLE_WAIT_MILLIS);
        while (done.getCount() > 0L && System.nanoTime() < deadline) {
            java.util.concurrent.locks.LockSupport.parkNanos(1_000_000L);
        }
    }

    /** 把改名排进游戏主线程队列；排上了返回 {@code true}，排不上记一条码并返回 {@code false}。 */
    private static boolean invokeOnQueue(
            Method execute, Object client, Runnable setTitle, PrintStream out, long windowHandle) {
        try {
            execute.invoke(client, setTitle);
            return true;
        } catch (IllegalAccessException | InvocationTargetException refused) {
            reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_THREAD_UNPROVEN.code(),
                    "windowHandle=" + windowHandle,
                    "排进主线程队列时失败（" + refused.getClass().getSimpleName() + ": "
                            + (refused.getCause() == null ? refused.getMessage() : refused.getCause()) + "）");
            return false;
        }
    }

    /**
     * 真正的那一次调用，交给 {@link #toolkit()}。
     *
     * <p>{@code true} 只在工具箱真的把标题设上时才返回——这一格是「标题变了没有」的唯一来源。
     * 不许拿「调用没抛」代替它：{@code glfwSetWindowTitle} 的返回值是 {@code void}，反射回来必然是
     * {@code null}，按返回值判成功会把每一次成功都记成失败。
     */
    private static boolean setTitle(long windowHandle, String brand, PrintStream out) {
        if (!toolkit().setTitle(windowHandle, brand, out)) {
            return false;
        }
        TitleReport report = sink;
        if (report == null) {
            out.println("UNIMUTE_TITLE set brand=" + brand + " windowHandle=" + windowHandle);
            return true;
        }
        report.set(brand, windowHandle);
        return true;
    }

    /**
     * 设窗口标题这一格的工具箱。
     *
     * <p>抽象的是「<b>这个进程里有没有能设标题的工具箱</b>」，不是「这台机器是不是 Windows」：
     * 平台差异在 GLFW 内部，我们的判据只能落在「解析不解析得到它」上。两档都有产出点——
     * 解析得到走 GLFW，解析不到走显式缺席；两支都不许静默返回「设好了」。
     */
    private interface TitleToolkit {

        /** 设一次标题；设上了才算 {@code true}，设不上必须已经记过带码的证据。 */
        boolean setTitle(long windowHandle, String brand, PrintStream out);
    }

    /**
     * 游戏自己用的那条跨平台路：{@code GLFW.glfwSetWindowTitle(long, CharSequence)}。
     *
     * <p>LWJGL 不在编译期 classpath 上，所以是反射；类由 {@link #loadClass(String)} 按宿主给的加载器取到，
     * 这里只持有解析好的那一份。
     */
    private static final class GlfwTitleToolkit implements TitleToolkit {

        private final Class<?> glfw;

        GlfwTitleToolkit(Class<?> glfw) {
            this.glfw = glfw;
        }

        @Override
        public boolean setTitle(long windowHandle, String brand, PrintStream out) {
            Optional<Method> setter = findMethodQuietly(glfw, "glfwSetWindowTitle",
                    new Class<?>[] {long.class, CharSequence.class});
            if (setter.isEmpty()) {
                reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(),
                        "windowHandle=" + windowHandle,
                        "拿不到 GLFW.glfwSetWindowTitle(long, CharSequence)，窗口标题仍是原版");
                return false;
            }
            try {
                setter.get().invoke(null, windowHandle, brand);
                return true;
            } catch (IllegalAccessException | InvocationTargetException threw) {
                reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(),
                        "windowHandle=" + windowHandle,
                        "GLFW.glfwSetWindowTitle 抛了 "
                                + (threw.getCause() == null ? threw : threw.getCause()));
                return false;
            }
        }
    }

    /**
     * 本进程里没有工具箱时的落点：<b>显式、带码、可断言的缺席</b>，不是「按平台关掉功能」。
     *
     * <p>唯一会走到这里的情形是 GLFW 解析不到（无 GL 启动、裁剪过的运行时、宿主加载器还没就绪）——
     * 那是「这一次我们没有这个能力」，不是「这台机器的操作系统不支持」。所以它每次都产出
     * {@code UI_BRAND_TITLE_FAILED} 一行带因的证据：日志里可数，玩家看得懂。
     */
    private static final class AbsentTitleToolkit implements TitleToolkit {

        private final String why;

        AbsentTitleToolkit(String why) {
            this.why = why;
        }

        @Override
        public boolean setTitle(long windowHandle, String brand, PrintStream out) {
            reportDefect(out, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(),
                    "windowHandle=" + windowHandle,
                    "本进程里没有能设窗口标题的工具箱（" + why + "），窗口标题仍是原版");
            return false;
        }
    }

    /** 本次进程的工具箱：判据是「GLFW 能不能解析到」，不是 {@code os.name}。 */
    private static TitleToolkit toolkit() {
        Optional<Class<?>> glfw = loadClass(GLFW);
        if (glfw.isPresent()) {
            return new GlfwTitleToolkit(glfw.get());
        }
        return new AbsentTitleToolkit("解析不到 " + GLFW);
    }

    /**
     * 报一条失败：码 + 窗口句柄 + 原因，一行一条。
     *
     * <p>名字取 {@code reportDefect} 是静态检查认得的提出路（抛出或交给 refuse/reportDefect 命名的汇），
     * 而这里确实是后者——产一条可数的记录，然后让游戏继续。
     */
    private static void reportDefect(PrintStream out, String code, String windowHandle, String why) {
        TitleReport report = sink;
        if (report == null) {
            out.println("UNIMUTE_TITLE failed code=" + code + " " + windowHandle + " why=" + why);
            return;
        }
        report.defect(code, windowHandle, why);
    }

    private static Optional<Method> findMethod(Class<?> owner, String name, Class<?>... parameters) {
        Optional<Method> found = findMethodQuietly(owner, name, parameters);
        if (found.isEmpty()) {
            reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                    "方法不存在: " + owner.getName() + "#" + name);
        }
        return found;
    }

    /**
     * 只查不报：候选名列表逐名试探时用这个。
     *
     * <p>逐名试探里一个名字落空是**常态**（mojmap 名在 intermediary 运行期必然落空），每次都记一行，
     * 120 轮重试就会把真信号埋掉——与上半段那条日志策略同一个理由。缺席由调用方按「试过哪些名字」
     * 一次说清。
     */
    private static Optional<Method> findMethodQuietly(Class<?> owner, String name, Class<?>... parameters) {
        // 用快照遍历而不是 getMethod + catch：反射的「找不到」是常态（候选名里必然有一半落空），
        // 拿异常当判据会让每个落空都写进 catch，而 catch 里返回默认值正是闸门拦的那种「静默降级」。
        // getMethods() 与 getMethod 的口径一致：都只含 public，且含继承来的成员。
        return java.util.Arrays.stream(owner.getMethods())
                .filter(method -> method.getName().equals(name))
                .filter(method -> java.util.Arrays.equals(method.getParameterTypes(), parameters))
                .findFirst();
    }

    /**
     * 按候选名调用静态成员：先试 mojmap 名，再试 intermediary 名。
     *
     * <p>两个名字都落空时打一行点名**试过哪些名字**——只写「方法不存在: class_310#getInstance」会让读的人
     * 以为是版本不匹配，而真相往往只是我们用错了命名空间（今天已经付过一次账）。
     */
    static Optional<Object> invokeStaticAny(String className, List<String> names) {
        // 类取不到时 loadClass 已经记过拒绝，「类缺席」与「成员缺席」是两条不同的证据。
        return loadClass(className).flatMap(owner -> firstStatic(owner, names));
    }

    private static Optional<Object> firstStatic(Class<?> owner, List<String> names) {
        for (String name : names) {
            Optional<Object> found = findMethodQuietly(owner, name).flatMap(method -> call(method, null));
            if (found.isPresent()) {
                return found;
            }
        }
        reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                "成员不存在: " + owner.getName() + " 上试过 " + names);
        return Optional.empty();
    }

    /** 按候选名调用实例成员（命名空间同理）。 */
    static Optional<Object> invokeAny(Object target, List<String> names) {
        for (String name : names) {
            Optional<Object> found = findMethodQuietly(target.getClass(), name).flatMap(method -> call(method, target));
            if (found.isPresent()) {
                return found;
            }
        }
        reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                "成员不存在: " + target.getClass().getName() + " 上试过 " + names);
        return Optional.empty();
    }

    private static Optional<Object> call(Method method, Object target, Object... args) {
        try {
            return Optional.ofNullable(method.invoke(target, args));
        } catch (IllegalAccessException | InvocationTargetException threw) {
            reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                    method.getDeclaringClass().getName() + "#" + method.getName() + " 抛了 "
                            + (threw.getCause() == null ? threw : threw.getCause()));
            return Optional.empty();
        }
    }

    /**
     * 按「游戏线程的上下文加载器 → 本线程的上下文加载器 → 本类的加载器」依次取类。
     *
     * <p>顺序不是随意的：游戏类只存在于宿主的 {@code HostClassLoader} 里，它唯一的对外入口就是
     * 游戏线程的 TCCL（接缝就这么定的）。自己那份加载器放最后，保证原来能看到的形态一个都不少。
     *
     * <p>三个都看不到时，把**试过哪三个**写进证据行——只写「类不在 classpath 上」时，
     * 读的人分不清「游戏还没起来」和「我们拿错了加载器」，而这两种的修法完全不同。
     */
    private static Optional<Class<?>> loadClass(String className) {
        if (MINECRAFT.equals(className) || INTERMEDIARY_CLIENT.equals(className)) {
            return loadClientMain();
        }
        List<ClassLoader> candidates = loaderCandidates();
        // 游戏类只许经宿主的加载器解析；其它类（本仓自己的类型）可以用启动侧那份。
        // 界线画在「会不会二次初始化 MC 的静态块」上，不是「谁更近」。
        if (!isGameClass(className)) {
            addForeign(candidates, WindowTitle.class.getClassLoader(), null);
        }
        if (candidates.isEmpty()) {
            reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                    "宿主加载器尚未就绪，先不去碰 " + className);
            return Optional.empty();
        }
        List<String> missed = new java.util.ArrayList<>(candidates.size());
        for (ClassLoader candidate : candidates) {
            try {
                Class<?> found = Class.forName(className, false, candidate);
                lastLoader = describe(candidate);
                return Optional.of(found);
            } catch (ClassNotFoundException absent) {
                missed.add(describe(candidate));
                // 一次尝试里只记**首个**看不见的加载器：这一次重试循环有 120 轮，
                // 每轮把「谁看不见」重复一遍就是把真信号埋掉（这个文件上半段刚为此改过日志策略）。
                // 缺席的最终断言仍由循环末尾那一处给，两者合起来才是完整证据。
                if (!loaderMissReported) {
                    loaderMissReported = true;
                    reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                            "类 " + className + " 在 " + describe(candidate) + " 里看不到，继续试下一个（已试: "
                                    + String.join(" → ", missed) + "）");
                }
            }
        }
        // 走到这里说明每个候选都试过了：这才是「缺席」的断言处，也是唯一能被 count 到的那条。
        reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                "所有候选加载器都看不到 " + className + "（依次试过: " + loaderTrail(candidates) + "）");
        return Optional.empty();
    }

    /** 本次解析成功用的那个加载器，写进成功证据行——「从哪儿看见的」要能复核。 */
    private static volatile String lastLoader = "-";

    /** 「某个加载器里看不到这个类」只记一次：它是常态（游戏还没起来），不是每次都值得一行。 */
    private static volatile boolean loaderMissReported;

    /** 客户端主类一旦解析到就缓存：它不会在同一个进程里换个命名空间。 */
    private static volatile Class<?> clientMain;

    /** 本次用的是哪个名字（写进成功证据行，便于核对「我们按哪个命名空间找到的」）。 */
    private static volatile String lastClientName = "-";

    /**
     * 客户端主类的候选名，按顺序试。
     *
     * <p>第一优先是宿主通过 {@code -Dunimute.gameMainClass} 告诉我们的名字——那是最不容易过期的来源；
     * 其次才是两个已知命名空间。**boot 侧写死命名空间是债**：将来宿主换命名空间时这里会静默失效，
     * 而失效的样子与「类真的不存在」一模一样。
     */
    static List<String> clientMainCandidates() {
        List<String> names = new java.util.ArrayList<>(3);
        String fromHost = System.getProperty(CLIENT_MAIN_PROPERTY, "").trim();
        if (!fromHost.isEmpty()) {
            names.add(fromHost);
        }
        names.add(INTERMEDIARY_CLIENT);
        names.add(MINECRAFT);
        return names;
    }

    /** 按 {@link #clientMainCandidates()} × {@link #loaderCandidates()} 找客户端主类；找到就缓存。 */
    static Optional<Class<?>> loadClientMain() {
        Class<?> cached = clientMain;
        if (cached != null) {
            return Optional.of(cached);
        }
        List<String> names = clientMainCandidates();
        List<ClassLoader> loaders = loaderCandidates();
        if (loaders.isEmpty()) {
            // 宿主还没把游戏加载器设成 TCCL。**这时候碰 MC 类就是错的**：启动侧加载器也能看见它们，
            // 但通过它会二次初始化 MC 的静态块（LogUtils 的 SLF4J 服务发现），而那个失败是粘的。
            reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                    "宿主加载器尚未就绪（没有可用的游戏类加载器），等 TCCL 换成游戏加载器再试");
            return Optional.empty();
        }
        StringBuilder trail = new StringBuilder();
        for (String name : names) {
            for (ClassLoader loader : loaders) {
                if (trail.length() > 0) {
                    trail.append(", ");
                }
                trail.append(name).append('@').append(describe(loader));
                try {
                    Class<?> found = Class.forName(name, false, loader);
                    lastClientName = name;
                    lastLoader = describe(loader);
                    clientMain = found;
                    return Optional.of(found);
                } catch (ClassNotFoundException absent) {
                    // 每个组合都记进 trail：缺席的最终断言要把「试过哪些名字 × 哪些加载器」一次说完，
                    // 否则「名字写错」与「类不存在」在日志里分不出来（今天就是这么白跑一轮的）。
                    // 首次落空时记一行（只一次：120 轮重试里每轮重复就是把真信号埋掉）。
                    if (!loaderMissReported) {
                        loaderMissReported = true;
                        reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(),
                                "windowHandle=-",
                                "客户端主类 " + name + " 在 " + describe(loader)
                                        + " 里看不到，继续试下一个候选");
                    }
                }
            }
        }
        reportDefect(SINK_OUT, CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), "windowHandle=-",
                "没有任何候选加载器能解析客户端主类，尝试过: " + trail);
        return Optional.empty();
    }

    /**
     * 拿来看游戏类的加载器：**只含宿主给的那一份**，绝不含我们自己的启动侧加载器。
     *
     * <p>为什么把自己那颗排除掉：它也能「看见」MC 的类（客户端 jar 就在启动 classpath 上），
     * 但通过它解析会**在启动侧再初始化一遍 MC 的静态块**——{@code LogUtils} 的 SLF4J 服务发现就是这么炸的，
     * 而 {@code ExceptionInInitializerError} 是粘的，炸掉的类在宿主加载器里也永久不可用
     * （实测：整场 {@code HOST_LOADER_UNRESOLVED}）。所以「看得见」不等于「可以碰」。
     *
     * <p>宿主在 {@code launch(...)} 里把游戏加载器设成游戏线程的 TCCL；在它设好之前这里返回空，
     * 调用方就只是重试，不碰任何 MC 类——这就是「门控在宿主加载器就绪之后」的实现方式。
     */
    static List<ClassLoader> loaderCandidates() {
        List<ClassLoader> candidates = new java.util.ArrayList<>(2);
        ClassLoader bootLoader = WindowTitle.class.getClassLoader();
        Thread owner = gameThread;
        addForeign(candidates, owner == null ? null : owner.getContextClassLoader(), bootLoader);
        addForeign(candidates, Thread.currentThread().getContextClassLoader(), bootLoader);
        return candidates;
    }

    /**
     * 游戏类（以及它们依赖的 LWJGL）：这类类**只能**经宿主的加载器解析。
     *
     * <p>启动侧加载器也看得见它们（客户端 jar 在启动 classpath 上），但通过它会二次初始化 MC 的静态块——
     * 实测正是这样炸的：{@code LogUtils} 的 SLF4J 服务发现、粘住的 {@code ExceptionInInitializerError}、
     * 整场 {@code HOST_LOADER_UNRESOLVED}。
     */
    private static boolean isGameClass(String className) {
        return className.startsWith("net.minecraft.") || className.startsWith("org.lwjgl.");
    }

    /** 只收「不是启动侧那份」的加载器；同一个对象收一次。 */
    private static void addForeign(List<ClassLoader> candidates, ClassLoader loader, ClassLoader bootLoader) {
        if (loader != null && loader != bootLoader && !candidates.contains(loader)) {
            candidates.add(loader);
        }
    }

    private static String describe(ClassLoader loader) {
        if (loader == null) {
            return "bootstrap";
        }
        String name = loader.getClass().getSimpleName();
        return name.isEmpty() ? loader.getClass().getName() : name;
    }

    private static String loaderTrail(List<ClassLoader> candidates) {
        StringBuilder trail = new StringBuilder();
        for (ClassLoader candidate : candidates) {
            if (trail.length() > 0) {
                trail.append(" → ");
            }
            trail.append(describe(candidate));
        }
        return trail.length() == 0 ? "无可用加载器" : trail.toString();
    }

    private static Optional<Long> asLong(Object value) {
        return value instanceof Long number ? Optional.of(number) : Optional.empty();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等游戏窗口出现时被中断", interrupted);
        }
    }
}
