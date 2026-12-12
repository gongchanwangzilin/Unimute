package dev.unimute.boot.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Arc2D;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.locks.LockSupport;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import dev.unimute.failure.EventCodes;
import dev.unimute.failure.HostCodes;

/**
 * 我们自己的启动界面：MC 起来之前那一段由我们画，MC 窗口一出现就退场。
 *
 * <p>这个窗口是<b>过渡形态</b>。最终形态是嵌进主界面的加载动画（由注入接管 MC 的加载覆盖层），
 * 所以过渡期的规矩是：<b>小、可关、自动关、不置顶、不挡输入</b>。
 *
 * <p>三条硬规矩，每一条都有对应的用例：
 * <ol>
 *   <li><b>阶段只推进到拿得出证据的那一格</b>（{@link SplashStep} 自带证据串）。没有证据的格子停在待办，
 *       分母是真实阶段数——不出现「已处理 1 / 共 1」这种自己造出来的完成度；</li>
 *   <li><b>任何终局都关窗</b>：成功立刻交棒；带码拒绝与崩溃先显示一行「码 + 理由」再关
 *       （{@link SplashTerminal}）；用户关窗、JVM 退出、硬超时另有三条兜底；</li>
 *   <li><b>界面上不出现内部类名</b>：模组一栏只列真实模组文件名，零模组就明说零模组。</li>
 * </ol>
 *
 * <p>日志只看<b>本次启动之后新增</b>的内容：偏移按字节记、按字节比——按字符比会把中文日志判成「文件被重建」，
 * 于是把上一轮的 {@code Backend library} 当成本轮的窗口证据（实测踩过）。
 */
public final class BootProgress implements AutoCloseable {

    /** 模组一栏显示几行；多的收成一行「还有 N 件，见报告」。 */
    private static final int MOD_ROWS = 6;

    /**
     * 版面：左边界、版面宽、每行高度与行间距。所有坐标都从这张表推出来，不许再写「大概在这个高度」的数。
     *
     * <p>实测踩过：统计行钉在 {@code y=162}、模组第一行从 {@code y=164} 开始，两者叠在一起，
     * 用户看到的是「已确认」和第一件模组的名字糊成一团。行高与间距只能有一份。
     */
    private static final int MARGIN_X = 32;
    private static final int CONTENT_WIDTH = 496;
    private static final int TITLE_HEIGHT = 32;
    private static final int LINE_HEIGHT = 20;
    private static final int MOD_LINE_HEIGHT = 17;
    private static final int ROW_GAP = 4;

    /** 进度条与转圈：都在版面底部，不再和任何一行文字抢位置。 */
    private static final int BAR_HEIGHT = 10;
    private static final int BAR_FROM_BOTTOM = 30;

    /** 行序：标题 / 阶段 / 模组汇总 / 模组逐行 / 状态 / 统计。 */
    private static final int TITLE_ROW = 0;
    private static final int STEP_ROW = 1;
    private static final int MOD_SUMMARY_ROW = 2;
    private static final int FIRST_MOD_ROW = 3;
    private static final int STATUS_ROW = FIRST_MOD_ROW + MOD_ROWS;
    private static final int COUNT_ROW = STATUS_ROW + 1;
    /**
     * 「本次启动说明」两行：上行写清单有几条（或写为什么没有），下行写第一条原文。
     *
     * <p>单独两行而不是塞进模组格：模组格回答「每件怎么了」，这一格回答「本次启动发现了什么」，
     * 后者包含不触发选择的 WARNING——那是玩家最该看见、而日志里没人读的那一半。
     */
    private static final int NOTES_HEADER_ROW = COUNT_ROW + 1;
    private static final int NOTES_ROW = NOTES_HEADER_ROW + 1;

    /** 尾部连续几行（状态 / 统计 / 说明抬头 / 说明正文）：{@code rows()} 按这个数字发矩形，不手数。 */
    private static final int TAIL_ROWS = NOTES_ROW - STATUS_ROW + 1;

    /**
     * 版面自上而下每一行的矩形——<b>摆放和验收共用这一份</b>。
     *
     * <p>界面按它摆，用例按它验「本行不压着上一行」：两处各算一份的话，压字这种缺陷在一次坐标调整之后
     * 还会回来，而且回来的时候没有任何东西会红。
     */
    static List<java.awt.Rectangle> rows() {
        List<java.awt.Rectangle> rows = new java.util.ArrayList<>(NOTES_ROW + 1);
        int y = 26;
        rows.add(new java.awt.Rectangle(MARGIN_X, y, CONTENT_WIDTH, TITLE_HEIGHT));
        y += TITLE_HEIGHT + ROW_GAP;
        rows.add(new java.awt.Rectangle(MARGIN_X, y, CONTENT_WIDTH, LINE_HEIGHT + 2));
        y += LINE_HEIGHT + 2 + ROW_GAP;
        rows.add(new java.awt.Rectangle(MARGIN_X, y, CONTENT_WIDTH, LINE_HEIGHT));
        y += LINE_HEIGHT + ROW_GAP;
        for (int index = 0; index < MOD_ROWS; index++) {
            rows.add(new java.awt.Rectangle(MARGIN_X + 12, y, CONTENT_WIDTH - 12, MOD_LINE_HEIGHT));
            y += MOD_LINE_HEIGHT + 1;
        }
        // 尾部四行：状态 / 统计 / 说明抬头 / 说明正文。**行数由行序常量决定，不在这里手数**——
        // 少发一行就是 `Index 12 out of bounds for length 12`（实测 splash=unavailable 的来源），
        // 而那个异常会把整个进度显示关掉，日志里只剩一行 unavailable。
        for (int tail = 0; tail < TAIL_ROWS; tail++) {
            rows.add(new java.awt.Rectangle(MARGIN_X, y, CONTENT_WIDTH, LINE_HEIGHT - 2));
            y += LINE_HEIGHT;
        }
        if (rows.size() != NOTES_ROW + 1) {
            throw new IllegalStateException("版面行数与行序常量不一致: 发出 " + rows.size()
                    + " 行，行序常量要求 " + (NOTES_ROW + 1) + " 行");
        }
        return List.copyOf(rows);
    }

    /** 行分隔符：控制台按它切行，旁听 stdout 时也按它切。 */
    private static final String NEWLINE = Character.toString(10);

    /** 字体回退顺序：先中文优先的系统字体，最后用 AWT 的逻辑字体。 */
    private static final List<String> FONT_PREFERENCE = List.of("Microsoft YaHei", "SimSun", "Dialog");

    /** 用来验证字体有没有中文字形的探针串：覆盖了阶段文案里出现的全部字。 */
    private static final String CJK_PROBE =
            "读取启动参数库与类表字节码注入入口点延迟主执行引导点火进入窗口已确认共模组无原版仅被拒绝加载器崩溃";

    /** 硬超时的配置属性（秒）。 */
    public static final String TIMEOUT_PROPERTY = "unimute.splash.timeout";

    /** 证据开关：设了就按真实界面代码离屏渲染一帧到该目录。 */
    public static final String DUMP_PROPERTY = "unimute.splash.dump";

    /**
     * 硬上限：这是我们<b>自己的</b>窗口的最长存活时间，不是「游戏起来没起来」的判据。
     *
     * <p>窗口现在要陪到标题屏就绪为止（资源加载实测 20~40 秒），30 秒会把还在加载的界面判成超时；
     * 120 秒只兜「永远等不到」这一种形态，超时也会留一行 {@code splash_closed reason=timeout}。
     */
    private static final long DEFAULT_TIMEOUT_SECONDS = 120L;

    /**
     * 「标题屏就绪」的证据，按优先级。
     *
     * <p>第一条是我们自己在标题屏 {@code init} 上打的（L5 的 {@code TitleScreenHook}）：它出现的时刻
     * 就是标题屏真的建好了。第二条是原版的兜底（声音系统在资源读完时起），用于我们的钩子没装上时
     * 窗口不至于一直挂着。两条都在 {@code latest.log} 里，都只认本次启动新增的内容。
     */
    private static final java.util.List<String> TITLE_READY_MARKERS = java.util.List.of(
            "unimute ui button", "Sound engine started",
            // 第十六轮实测：这一发进了世界，而上面两条都在观察起点之前就滚过去了，于是门闩始终关着，
            // 标题一次都没改，汇总记成 `result=absent attempts=0`——那不是「游戏没起来」，是我们在错误的信号上等。
            // `Preparing spawn area` 说明已经离开标题屏在装载世界：此刻 JVM 的静态初始化早成功了，
            // 给 WindowTitle 开门是安全的，而且窗口还在，标题仍然该被改掉。
            "Preparing spawn area");

    /** 已经打过「界面置顶」那行没有（只打一次，日志里不刷屏）。 */
    private volatile boolean overlayAnnounced;

    private final SplashText text;
    private final PrintStream out;
    /** 有图形环境的那些部件；无头模式为空——空不是「缺了本该有的东西」，是这个模式不需要显示器。 */
    private final Optional<View> view;
    /** 证据开关在构造时就解析成路径：没设就是"这次不要证据图"，不是"缺了本该有的东西"。 */
    private final Optional<Path> dumpDirectory;
    private final SplashTerminal terminal;
    /** 装到 {@code System.out} 上的旁听流；无头模式与用例里没有。 */
    private final Optional<StepTap> tap;

    private volatile SplashStep step = SplashStep.ARGUMENTS;
    /** 真正见过证据的格子。计数用它，**不用序号**——否则跳过一格也会被算成「已确认」。 */
    private final java.util.Set<SplashStep> seen = java.util.EnumSet.noneOf(SplashStep.class);
    private volatile String modSummary = "";
    private volatile SplashMods.Snapshot mods = SplashMods.unavailable("");
    private volatile SplashArbitration.Snapshot arbitration =
            new SplashArbitration.Snapshot(SplashArbitration.Status.ABSENT, List.of(), "");
    private volatile boolean closed;

    private BootProgress(SplashText text, PrintStream out, Optional<View> view, Optional<PrintStream> stdoutToTap) {
        this.text = text;
        this.out = out;
        this.view = view;
        this.dumpDirectory = Optional.ofNullable(System.getProperty(DUMP_PROPERTY))
                .filter(value -> !value.isBlank())
                .map(Path::of);
        this.terminal = SplashTerminal.of(this::showStatus, this::disposeFrame);
        this.tap = stdoutToTap.map(original -> new StepTap(original, this::onStdoutLine));
    }

    /** 打开启动界面；无图形环境时返回只打日志的实现。 */
    public static BootProgress open(String version, Path gameDirectory) {
        return open(version, gameDirectory, System.out);
    }

    static BootProgress open(String version, Path gameDirectory, PrintStream out) {
        // 「无头」的判据只有一处（`HeadlessMode`）：无屏幕，或命令行要了 `--headless`。
        // 只看 `isHeadless()` 会让「有桌面 + 跑自动化」这一种也开窗口，然后等它的 120 秒硬上限。
        if (dev.unimute.boot.HeadlessMode.active()) {
            out.println("UNIMUTE_PROGRESS headless=1 source=" + dev.unimute.boot.HeadlessMode.source()
                    + " version=" + version);
            return headless(out);
        }
        try {
            return openWindow(version, gameDirectory, out);
        } catch (RuntimeException | java.awt.AWTError undrawable) {
            BootProgress fallback = headless(out);
            fallback.reportDefect("启动窗口画不出来，本次只在日志里报阶段", undrawable);
            return fallback;
        }
    }

    /**
     * 画不出启动窗口时的唯一出口。
     *
     * <p>这一路此前是空的：窗口构造在 {@code try}-with-resources 的<b>资源获取</b>位置上，
     * 它抛出去就没有任何 catch 接住，进程直接死在 main 里，桌面上既没有启动窗口也没有失败页——
     * 那正是「点了启动，什么都没发生」。现在退回逐阶段日志，后面的失败页照常能画。
     */
    private void reportDefect(String reason, Throwable cause) {
        out.println("UNIMUTE_PROGRESS splash=unavailable reason=" + reason + " · " + cause);
        out.flush();
    }

    /**
     * 窗口标题：**只由这一处产出**，输入就是完整的品牌串。
     *
     * <p>不加任何前缀——`version` 本身已经是 `Unimute <launcherVersion> (<mcVersion>)`
     * （{@code UnimuteEntry.versionString} 与 {@code ClientBrand} 同一个形态）。这里再拼一次
     * {@code SplashText} 的 "title" 就会得到「Unimute Unimute 0.1.0-… (1.20.1)」，
     * 而那正是 2026-11-29 用户截图里的那串。
     */
    static String windowTitle(String version) {
        return version;
    }

    /** 一行字的像素宽度：用一张 1×1 图取 {@code FontMetrics}，无头环境同样算得出。 */
    static int textWidth(Font font, String text) {
        java.awt.image.BufferedImage probe =
                new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        java.awt.Graphics2D graphics = probe.createGraphics();
        int width = graphics.getFontMetrics(font).stringWidth(text);
        graphics.dispose();
        return width;
    }

    /**
     * 「这一行会不会被裁掉」的自动判据：每次启动自己量一遍，超宽就打一行带着数字的告警。
     *
     * <p><b>为什么要它</b>：玩家截图里那行版本串被切掉了一半，当时分不清是我们的字符串太长，
     * 还是绘制起点跑出了窗口。后来量出来我们的串只有 33 个字符 ≈ 200 像素，任何常见宽度都放得下，
     * 裁切只能来自绘制起点（宿主侧）。结论不该只活在一次口头测量里——放成每次启动都跑的检查，
     * 字符串将来真的变长了，这里当场就有一行证据，不用等人再看一张截图。
     *
     * <p>放得下也打一行（{@code ok}）：**「没报警」和「没检查」在日志里必须长得不一样**。
     *
     * @return 放得下为 {@code true}
     */
    static boolean checkFits(String where, String text, Font font, int available, PrintStream out) {
        int px = textWidth(font, text);
        boolean fits = px <= available;
        out.println((fits ? "ui truncation ok" : "ui truncation risk")
                + " where=" + where + " text=\"" + text + "\" px=" + px + " avail=" + available);
        return fits;
    }

    private static BootProgress openWindow(String version, Path gameDirectory, PrintStream out) {
        Font font = pickFont();
        // 早期一律英文（ASCII），**不**因为 AWT 这个字体能画 CJK 就切中文：屏幕上那几行不一定由它画，
        // 而 MC 的字体在资源就绪之前没有 CJK 字形（用户实测：早期是方框，临近加载完成才变正常）。
        // 探测结果只进自检行，供将来「要不要捆一份 CJK 字体」这个决定用。
        SplashText text = SplashText.EARLY;
        SplashText.requireAsciiEarly();
        boolean cjk = font.canDisplayUpTo(CJK_PROBE) == -1;
        out.println("UNIMUTE_UI_TEXT stage=early renderer=awt-splash font=" + font.getFamily()
                + " cjk=" + cjk + " table=en rule=ascii-only " + SplashText.asciiAudit());

        // 标题只由一处产出：`version` 本身就是完整的品牌串（UnimuteEntry.versionString /
        // ClientBrand 同一个形态）。这里再拼一次 SplashText 的 "title" 就会得到
        // 「Unimute Unimute 0.1.0-… (1.20.1)」——一个事实两个产出方，今天已经栽过一次。
        JFrame frame = new JFrame(windowTitle(version));
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setResizable(false);
        PaintPanel panel = new PaintPanel();
        panel.setLayout(null);
        frame.setContentPane(panel);
        List<java.awt.Rectangle> rows = rows();
        frame.setSize(MARGIN_X * 2 + CONTENT_WIDTH, rows.get(rows.size() - 1).y
                + rows.get(rows.size() - 1).height + BAR_FROM_BOTTOM + 10);
        frame.setLocationRelativeTo(null);

        JLabel title = new JLabel(version);
        title.setFont(font.deriveFont(Font.BOLD, 22f));
        title.setForeground(new Color(0xE6E6E6));
        title.setBounds(rows.get(TITLE_ROW));
        checkFits("splash-title", version, title.getFont(), rows.get(TITLE_ROW).width, out);
        JLabel stepLabel = new JLabel();
        stepLabel.setFont(font.deriveFont(Font.PLAIN, 16f));
        stepLabel.setForeground(new Color(0x9AD1FF));
        stepLabel.setBounds(rows.get(STEP_ROW));
        JLabel modLabel = new JLabel();
        modLabel.setFont(font.deriveFont(Font.PLAIN, 13f));
        modLabel.setForeground(new Color(0xB0B0B0));
        modLabel.setBounds(rows.get(MOD_SUMMARY_ROW));
        java.util.List<JLabel> modRows = new java.util.ArrayList<>();
        for (int index = 0; index < MOD_ROWS; index++) {
            JLabel row = new JLabel();
            row.setFont(font.deriveFont(Font.PLAIN, 12f));
            row.setForeground(new Color(0xB0B0B0));
            row.setBounds(rows.get(FIRST_MOD_ROW + index).x, rows.get(FIRST_MOD_ROW + index).y,
                    rows.get(FIRST_MOD_ROW + index).width, rows.get(FIRST_MOD_ROW + index).height);
            modRows.add(row);
            panel.add(row);
        }
        JLabel countLabel = new JLabel();
        countLabel.setFont(font.deriveFont(Font.PLAIN, 13f));
        countLabel.setForeground(new Color(0xB0B0B0));
        countLabel.setBounds(rows.get(COUNT_ROW));
        JLabel statusLabel = new JLabel();
        statusLabel.setFont(font.deriveFont(Font.PLAIN, 13f));
        statusLabel.setForeground(new Color(0xFF9A9A));
        statusLabel.setBounds(rows.get(STATUS_ROW));
        JLabel notesHeader = new JLabel();
        notesHeader.setFont(font.deriveFont(Font.PLAIN, 13f));
        notesHeader.setForeground(new Color(0xB0B0B0));
        notesHeader.setBounds(rows.get(NOTES_HEADER_ROW));
        JLabel notesLine = new JLabel();
        notesLine.setFont(font.deriveFont(Font.PLAIN, 12f));
        notesLine.setForeground(new Color(0xB0B0B0));
        notesLine.setBounds(rows.get(NOTES_ROW));
        for (JLabel label : List.of(title, stepLabel, modLabel, countLabel, statusLabel, notesHeader, notesLine)) {
            panel.add(label);
        }

        View view = new View(frame, panel, stepLabel, modLabel, countLabel, statusLabel, notesHeader, notesLine,
                List.copyOf(modRows));
        BootProgress progress = new BootProgress(text, out, Optional.of(view), Optional.of(System.out));
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                progress.shutdown("user", null);
            }
        });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> progress.shutdown("jvm-exit", null)));
        progress.observe(SplashStep.ARGUMENTS);
        SwingUtilities.invokeLater(() -> {
            frame.setAlwaysOnTop(true);
            frame.setVisible(true);
        });
        out.println("UNIMUTE_PROGRESS splash_frame title=" + frame.getTitle()
                + " size=" + frame.getWidth() + "x" + frame.getHeight()
                + " overlay=always-on-top closes=title-screen");
        // 接缝的台账打在同一个进程的 stdout 上：旁听它，阶段就不必靠猜。
        progress.tap.ifPresent(System::setOut);
        progress.watch(gameDirectory);
        return progress;
    }

    /** 无图形环境的实现：逐阶段一行日志。用例也走这里，不依赖显示器。 */
    static BootProgress headless(PrintStream out) {
        return new BootProgress(SplashText.forGlyphs(false), out, Optional.empty(), Optional.empty());
    }

    /**
     * 「本次启动说明」那一格：读宿主落的 {@code unimute-arbitration.txt}，四档各打一行台账。
     *
     * <p>四档分着写的理由与 {@link SplashArbitration.Status} 一致：`没写` / `写了是空的` / `有内容` /
     * `读不出来` 后果各不同，合成一行「说明不可用」会让读者以为我们的 bug 只有一种。
     *
     * <p>读在模组格之前：模组列表可能一件都没有（原版启动），而「本次发现了什么」恰恰是那种启动里
     * 最需要说的一句话——先读它，才不会因为「零模组」提前返回而整格消失。
     */
    private void recordNotes(Path gameDirectory) {
        arbitration = SplashArbitration.read(gameDirectory, out::println);
        if (arbitration.status() == SplashArbitration.Status.UNREADABLE) {
            return;
        }
        out.println("UNIMUTE_PROGRESS arbitration=" + switch (arbitration.status()) {
            case ABSENT -> "absent";
            case EMPTY -> "empty";
            case PRESENT -> "present";
            case UNREADABLE -> throw new IllegalStateException("UNREADABLE 已由拒绝汇落过台账，不该走到这里");
        } + " lines=" + arbitration.lines().size()
                + (arbitration.reason().isEmpty() ? "" : " reason=" + arbitration.reason()));
    }

    /**
     * 本轮的模组一栏。
     *
     * <p>零模组就明说零模组；有模组就读 {@code unimute-report.json}，<b>报告里写什么就显示什么</b>：
     * 被拒的模组也占一行，状态缺了就写「未知」，读不到就写「报告不可用」——空列表会被读成「没有模组」。
     */
    public void begin(Path gameDirectory, List<Path> modJars) {
        out.println("UNIMUTE_PROGRESS mods=" + modJars.size());
        recordNotes(gameDirectory);
        if (modJars.isEmpty()) {
            mods = SplashMods.unavailable("");
            modSummary = text.get("noMods");
            render();
            return;
        }
        // 这一行必须说「本次跑的是谁」。盘上那份 unimute-report.json 是**上一次**启动写的，
        // 直接读它会把上一件的结论贴到这一件上（实测：跑 solmaid 报 mod=jade，跑 Jade 报 mod=krypton）。
        // 所以 `mod=` 逐件取自本次的 jar 列表，报告只在它确实由**这个进程**写出来时才算数——
        // 判据是报告里的 run 身份（pid + JVM 启动时刻），不是文件修改时间：后者答「新不新」，
        // 我们要的是「谁写的」（实测四次启动三次读到上一轮，就因为中间有一步把旧文件碰新了）。
        SplashMods.Origin origin = SplashMods.originOf(gameDirectory, out::println);
        boolean reportOfThisRun = origin == SplashMods.Origin.THIS_RUN;
        // 三句说的是三件事，各自后果不同：还没开始写（等一会就好）、读到上一次的（这一轮的结论还没落下）、
        // 盘上那份是坏的（上一个进程被强杀时写了一半）。合成一句「报告不可用」会让读者以为我们的 bug 只有一种。
        mods = switch (origin) {
            case THIS_RUN -> SplashMods.read(gameDirectory);
            case OTHER_RUN -> SplashMods.unavailable(
                    "本次统计还没写完（" + SplashMods.REPORT_FILE + " 上还留着上一次启动的报告，已忽略）");
            case NONE -> SplashMods.unavailable("本次统计还没开始写（本次启动还没产出报告）");
            case UNREADABLE -> SplashMods.unavailable("盘上那份 " + SplashMods.REPORT_FILE
                    + " 读不出来（多半是上一次启动被强杀时只写了一半），已忽略");
        };
        modSummary = summaryLine(mods);
        for (Path jar : modJars) {
            String name = jar.getFileName().toString();
            Optional<SplashMods.Mod> reported = reportOfThisRun
                    ? mods.mods().stream().filter(mod -> mod.id().equalsIgnoreCase(name)).findFirst()
                    : Optional.empty();
            out.println("UNIMUTE_PROGRESS mod=" + reported.map(SplashMods.Mod::id).orElse(name)
                    + " jar=" + name
                    + " loader=" + reported.map(SplashMods.Mod::loader).orElse("")
                    + " state=" + reported.map(mod -> mod.state().name()).orElse(SplashMods.State.UNKNOWN.name())
                    + " code=" + reported.map(SplashMods.Mod::code).orElse(freshnessCode(origin))
                    + " gaps=" + reported.map(mod -> String.join(",", mod.gaps())).orElse("")
                    + " report=" + switch (origin) {
                        case THIS_RUN -> "this-run";
                        case NONE -> "none";
                        case OTHER_RUN -> "stale";
                        case UNREADABLE -> "unreadable";
                    });
        }
        out.println("UNIMUTE_PROGRESS mods-summary=" + modSummary);
        render();
    }

    /**
     * 报告没给出这一件的结论时的那一格码：三种情况是**三件事**，不许合成一个。
     *
     * <ul>
     *   <li>{@code REPORT_ENTRY_MISSING}——本次报告确实写了，但里面没有这一件；</li>
     *   <li>{@code REPORT_PENDING}——本次还没生成报告（启动早期，盘上那份压根不存在）；</li>
     *   <li>{@code REPORT_STALE}——盘上那份存在，但它是上一次启动留下的；</li>
     *   <li>{@code UI_LOAD_REPORT_UNREADABLE}——盘上那份存在但读不出来（半截 JSON 之类）。</li>
     * </ul>
     *
     * <p>后两者原来合成 {@code REPORT_STALE}，于是启动早期的正常状态被读成「读到了旧账」——
     * 同一进程里先判「旧」再写「新」，读者会以为出错。**「还没生成」与「读到旧的」后果完全不同：
     * 前者等一会就好，后者说明这一轮的结论没写下来。**
     */
    private static String freshnessCode(SplashMods.Origin origin) {
        return switch (origin) {
            // 常量而不是裸串（码表是唯一入口）：L6 那一侧写的是裸串，合进来时按我们的规矩换回常量。
            case THIS_RUN -> EventCodes.REPORT_ENTRY_MISSING;
            case NONE -> EventCodes.REPORT_PENDING;
            case OTHER_RUN -> EventCodes.REPORT_STALE;
            // 第四档是 L6 新加的那一档：半截报告读不出来单独成档，码登记在 HostCodes 里（本处才是这一档的产出方）。
            case UNREADABLE -> HostCodes.UI_LOAD_REPORT_UNREADABLE;
        };
    }

    /** 一行汇总：各状态各几件，总数取报告里的真实件数。 */
    private String summaryLine(SplashMods.Snapshot snapshot) {
        if (!snapshot.available()) {
            return text.get("reportUnavailable") + ": " + snapshot.unavailableReason();
        }
        return text.get("loaded") + " " + snapshot.count(SplashMods.State.LOADED)
                + " · " + text.get("partial") + " " + snapshot.count(SplashMods.State.PARTIAL)
                + " · " + text.get("refusedMods") + " " + snapshot.count(SplashMods.State.REFUSED)
                + " · " + text.get("unknown") + " " + snapshot.count(SplashMods.State.UNKNOWN)
                + " / " + text.get("total") + " " + snapshot.mods().size();
    }

    /**
     * 粗粒度轨迹的一行日志：<b>窗口的进度不看它</b>（窗口只看 {@link SplashStep} 的证据），
     * 它只负责在日志里留下「本进程走到哪一段」的顺序记录。
     *
     * <p>产出方在宿主侧（转换/预检/注入/入口点都发生在宿主里），本类只提供这一格写入点；
     * 也就是说这条轨迹目前<b>没有</b>产品调用方，不能拿它当「阶段机已经接通」的证据。
     */
    public void advance(BootPhase next, String mod, int handled, int totalCount) {
        if (closed) {
            return;
        }
        out.println("UNIMUTE_PROGRESS phase=" + next.name() + " label=" + labelFor(next)
                + " handled=" + handled + " total=" + totalCount
                + " mod=" + (mod == null || mod.isBlank() ? "-" : mod));
    }

    /** 阶段文案：中文表可用就用中文，否则英文。 */
    public String labelFor(BootPhase value) {
        return text.chinese() ? value.zhLabel() : value.enLabel();
    }

    /** 窗口上的阶段文案（人话），供证据行与用例共用。 */
    public String stepLabel(SplashStep value) {
        return text.chinese() ? value.zhLabel() : value.enLabel();
    }

    /**
     * 成功：交棒给游戏，立刻关窗。
     *
     * <p>{@code handover} 那格写清是<b>什么</b>把我们换下来的：{@code title-screen} 表示标题屏已经建好，
     * 用户看到的是我们的界面一直陪到那一步；{@code client-window} 是兜底（我们的钩子没打印，窗口只是出现）。
     */
    public void succeeded() {
        succeeded("client-window");
    }

    private void succeeded(String handover) {
        out.println("UNIMUTE_PROGRESS outcome=success step=" + step.name()
                + " confirmed=" + seen.size() + " total=" + SplashStep.count() + " handover=" + handover);
        terminal.success();
    }

    /** 带码拒绝：显示一行「码 + 理由」，留够时间再关。 */
    public void refused(String code, String detail) {
        out.println("UNIMUTE_PROGRESS outcome=refused code=" + code);
        terminal.failure(SplashTerminal.failureLine(text.get("refused"), code, detail));
    }

    /** 崩溃：与拒绝同形，措辞不同。 */
    public void crashed(String code, String detail) {
        out.println("UNIMUTE_PROGRESS outcome=crashed code=" + code);
        terminal.failure(SplashTerminal.failureLine(text.get("crashed"), code, detail));
    }

    /**
     * 终局交给启动前失败页（{@link BootFailureWindow}）：记一行日志，立刻关窗让位。
     *
     * <p>不在启动窗口上停那三秒：失败页显示的是同一句话，而且它不会自己消失。两个窗口一前一后
     * 各停三秒，用户看到的是「转圈 → 闪一下 → 又一个窗口」，比只留一个更吓人。
     */
    public void handOver(String code) {
        out.println("UNIMUTE_PROGRESS outcome=failure-page code=" + code);
        terminal.shutdown();
    }

    /** 这条终局是不是已经关过窗了（用例与脚本判「到底关没关」）。 */
    public boolean disposed() {
        return terminal.isDisposed();
    }

    /** 主机 stdout 的一行：只有能当证据的那几格才推进。 */
    private void onStdoutLine(String line) {
        for (SplashStep candidate : SplashStep.values()) {
            if (candidate.stdoutMarker().filter(line::contains).isPresent()) {
                observe(candidate);
            }
        }
    }

    /**
     * 记下「这一格见过证据」。
     *
     * <p>行首那一格只用来显示「正在做什么」，取见过的最大序号；**计数取见过的格子数**。
     * 用序号当计数会把跳过的格子算成已确认——界面上就成了又一份编出来的完成度。
     */
    private void observe(SplashStep reached) {
        if (closed || !seen.add(reached)) {
            return;
        }
        if (reached.ordinal() > step.ordinal()) {
            step = reached;
        }
        out.println("UNIMUTE_PROGRESS step=" + reached.name() + " label=" + stepLabel(reached)
                + " confirmed=" + seen.size() + " total=" + SplashStep.count());
        render();
    }

    /** 已确认的格子数。 */
    private int observed() {
        return seen.size();
    }

    private void render() {
        SplashStep current = step;
        int done = observed();
        String mods = modSummary;
        view.ifPresent(present -> SwingUtilities.invokeLater(() -> {
            present.stepLabel().setText(text.get("phase") + " " + Math.max(1, Math.min(done, SplashStep.count()))
                    + "/" + SplashStep.count() + " · " + stepLabel(current));
            present.modLabel().setText(text.get("mod") + ": " + mods);
            renderModRows(present);
            present.countLabel().setText(text.get("observed") + " " + done + " / " + text.get("total") + " "
                    + SplashStep.count());
            present.notesHeader().setText(text.get("notes") + ": " + notesHeaderText());
            present.notesLine().setText(notesLineText());
            present.notesLine().setForeground(notesColor());
            present.panel().setProgress(done / (float) SplashStep.count());
            present.panel().repaint();
            dumpFrame(present.panel());
        }));
    }

    /** 逐行填模组：每件一行，被拒的也占一行；超出的收成一行「还有 N 件，见报告」。 */
    private void renderModRows(View present) {
        SplashMods.Snapshot snapshot = mods;
        List<JLabel> rows = present.modRows();
        for (int index = 0; index < rows.size(); index++) {
            JLabel row = rows.get(index);
            boolean overflow = index == rows.size() - 1 && snapshot.mods().size() > rows.size();
            if (overflow) {
                row.setForeground(new Color(0x8A8A8A));
                row.setText(text.get("moreMods") + " " + (snapshot.mods().size() - rows.size() + 1));
                continue;
            }
            if (index >= snapshot.mods().size()) {
                row.setText("");
                continue;
            }
            SplashMods.Mod mod = snapshot.mods().get(index);
            row.setForeground(colorOf(mod.state()));
            row.setText("· " + mod.line(this::stateLabel));
        }
    }

    /**
     * 说明格的上行：有几条，或为什么没有。
     *
     * <p>四档用四句话，其中「宿主没写」与「写了但空」都<b>不进</b>「0 条」那个形状——把这两件事写成 0，
     * 玩家会以为本次启动确实干干净净，而其中一种是我们的写方没做到。
     */
    private String notesHeaderText() {
        SplashArbitration.Snapshot snapshot = arbitration;
        return switch (snapshot.status()) {
            case PRESENT -> snapshot.lines().size() + " " + text.get("noteLines");
            case ABSENT -> text.get("notesNone");
            case EMPTY -> text.get("notesEmpty");
            case UNREADABLE -> text.get("notesUnreadable");
        };
    }

    /** 说明格的下行：第一条原文（写方给的行是 ASCII，符合早期界面口径）；没有内容时说出是哪个文件。 */
    private String notesLineText() {
        SplashArbitration.Snapshot snapshot = arbitration;
        if (!snapshot.available()) {
            return text.get("notesFile") + ": " + SplashArbitration.SUMMARY_FILE;
        }
        String first = snapshot.lines().get(0);
        int rest = snapshot.lines().size() - 1;
        return "· " + first + (rest > 0 ? " (" + text.get("moreMods") + " " + rest + ")" : "");
    }

    private java.awt.Color notesColor() {
        return switch (arbitration.status()) {
            case PRESENT -> new java.awt.Color(0xFFD08A);
            case ABSENT -> new java.awt.Color(0x8A8A8A);
            case EMPTY, UNREADABLE -> new java.awt.Color(0xFF9A9A);
        };
    }

    private String stateLabel(SplashMods.State state) {
        return text.chinese() ? state.zhLabel() : state.enLabel();
    }

    private static Color colorOf(SplashMods.State state) {
        return switch (state) {
            case LOADED -> new Color(0xB0B0B0);
            case PARTIAL -> new Color(0xFFD08A);
            case REFUSED -> new Color(0xFF9A9A);
            case UNKNOWN -> new Color(0xE8E08A);
        };
    }

    private void showStatus(String line) {
        out.println("UNIMUTE_PROGRESS status=" + line);
        view.ifPresent(present -> SwingUtilities.invokeLater(() -> {
            present.statusLabel().setText(line);
            present.panel().repaint();
            dumpFrame(present.panel());
        }));
    }

    /**
     * 观察关窗条件：客户端日志里每出现一格新证据就推进一格，窗口一出现就交棒。
     *
     * <p>日志只看本次启动之后新增的内容，并且能识别「文件被重建」——客户端启动时会新建
     * {@code latest.log}，比旧偏移短，那时候必须从头读。
     */
    private void watch(Path gameDirectory) {
        Path log = gameDirectory.resolve("logs").resolve("latest.log");
        long startOffset = logLength(log);
        long timeoutSeconds = Long.getLong(TIMEOUT_PROPERTY, DEFAULT_TIMEOUT_SECONDS);
        Thread watcher = new Thread(() -> {
            long started = System.currentTimeMillis();
            while (!closed) {
                for (SplashStep candidate : SplashStep.values()) {
                    boolean seen = candidate.logMarker()
                            .filter(marker -> logContainsSince(log, startOffset, marker))
                            .isPresent();
                    if (seen) {
                        observe(candidate);
                    }
                }
                java.util.Optional<String> ready = titleReady(log, startOffset);
                // 标题屏就绪 = 游戏主循环已经在跑，MC 的静态初始化已经成功。
                // 这是给 WindowTitle 开门的唯一信号：那之前它一次都不许碰 MC 的类（代价见 WindowTitle#MAIN_LOOP）。
                // 主循环开始：看门狗到这里收工（它守的是启动期），并把这一格写进心跳文件。
                ready.ifPresent(marker -> {
                    WindowTitle.mainLoopStarted("latest.log:" + marker);
                    dev.unimute.boot.watchdog.Watchdog.stage(
                            dev.unimute.boot.watchdog.Watchdog.STAGE_MAIN_LOOP, "latest.log:" + marker, 0);
                    dev.unimute.boot.watchdog.Watchdog.complete();
                });
                if (step == SplashStep.WINDOW) {
                    if (ready.isPresent()) {
                        succeeded("title-screen");
                        return;
                    }
                    if (!overlayAnnounced) {
                        overlayAnnounced = true;
                        showStatus(text.get("overlay"));
                    }
                }
                if (System.currentTimeMillis() - started > timeoutSeconds * 1000L) {
                    shutdown("timeout", "超过 " + timeoutSeconds + " 秒硬上限");
                    return;
                }
                LockSupport.parkNanos(300_000_000L);
            }
        }, "unimute-splash-watch");
        watcher.setUncaughtExceptionHandler((thread, error) -> shutdown("watcher-failed", String.valueOf(error)));
        watcher.setDaemon(true);
        watcher.start();
    }

    /**
     * 标题屏就绪了没有：只在这几行<b>本次新增</b>的日志里找。
     *
     * <p>窗口出现不等于加载完了。实测用户看到的形态是：我们的界面在 {@code Backend library} 那一行就退场，
     * 之后原版的红底加载屏独占屏幕二十多秒——播放器会认为「我们的加载器只是跑了一段，然后就把原版放出来了」。
     * 所以收窗的条件改成「标题屏建好了」，从窗口出现到那一步之间，我们的界面一直压在上面。
     */
    static java.util.Optional<String> titleReady(Path log, long offset) {
        return TITLE_READY_MARKERS.stream()
                .filter(marker -> logContainsSince(log, offset, marker))
                .findFirst();
    }

    /** 兜底路径的唯一出口：打一行证据，然后销毁窗口，并把 stdout 交还原主。 */
    private void shutdown(String reason, String detail) {
        if (closed) {
            return;
        }
        closed = true;
        out.println("UNIMUTE_PROGRESS splash_closed reason=" + reason + (detail == null ? "" : " detail=" + detail));
        terminal.shutdown();
    }

    /** 真正销毁窗口；被多条终局路径重复调用也只销毁一次。 */
    private void disposeFrame() {
        tap.filter(installed -> System.out == installed)
                .ifPresent(installed -> System.setOut(installed.delegate()));
        view.ifPresent(present -> SwingUtilities.invokeLater(() -> {
            present.frame().setVisible(false);
            present.frame().dispose();
        }));
    }

    @Override
    public void close() {
        shutdown("closed", null);
    }

    /** 只在设了证据开关时导帧：没设就没有这一帧，界面本身照常渲染。 */
    private void dumpFrame(JPanel panel) {
        dumpDirectory.ifPresent(directory -> writeFrame(directory, panel));
    }

    private void writeFrame(Path directory, JPanel panel) {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                Math.max(1, panel.getWidth()), Math.max(1, panel.getHeight()),
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        panel.paint(graphics);
        graphics.dispose();
        Path file = directory.resolve("splash-" + step.name() + ".png");
        try {
            Files.createDirectories(file.getParent());
            javax.imageio.ImageIO.write(image, "png", file.toFile());
            out.println("UNIMUTE_PROGRESS splash_dump=" + file);
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("无法写出启动界面帧: " + file, unreadable);
        }
    }

    private static long logLength(Path log) {
        try {
            return Files.isRegularFile(log) ? Files.size(log) : 0L;
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("无法读取客户端日志大小: " + log, unreadable);
        }
    }

    /**
     * 只看本次启动新增的内容，字节对字节。
     *
     * <p>文件比记录的偏移短，说明它被重建过（客户端启动时会新建 latest.log）——这时从头读：
     * 整份新文件都属于本次启动。偏移是字节数，比较也必须用字节数；用字符数比会把中文日志一律判成重建，
     * 于是上一轮的窗口标记成了这一轮的证据。
     */
    static boolean logContainsSince(Path log, long offset, String marker) {
        if (!Files.isRegularFile(log)) {
            return false;
        }
        try {
            byte[] content = Files.readAllBytes(log);
            int from = content.length < offset ? 0 : (int) offset;
            String fresh = new String(content, from, content.length - from, StandardCharsets.UTF_8);
            return fresh.contains(marker);
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("无法读取客户端日志: " + log, unreadable);
        }
    }

    /**
     * 字体探测：按顺序挑第一个「系统里装了且真的能画中文」的字体。
     *
     * <p>失败页（{@link BootFailureWindow}）用同一份判据——两处各挑一份，就会在两处各挑错一次。
     */
    static Font pickFont() {
        Set<String> available = new TreeSet<>();
        for (String family : GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()) {
            available.add(family);
        }
        for (String family : FONT_PREFERENCE) {
            if (!available.contains(family)) {
                continue;
            }
            Font candidate = new Font(family, Font.PLAIN, 14);
            if (candidate.canDisplayUpTo(CJK_PROBE) == -1) {
                return candidate;
            }
        }
        return new Font(Font.DIALOG, Font.PLAIN, 14);
    }

    /** 图形环境的那几个部件：只有它们需要显示器，所以整组装进一个 Optional。 */
    private record View(JFrame frame, PaintPanel panel, JLabel stepLabel, JLabel modLabel,
                        JLabel countLabel, JLabel statusLabel, JLabel notesHeader, JLabel notesLine,
                        List<JLabel> modRows) {
    }

    /**
     * 旁听 {@code System.out}：原样透传，同时把完整的行交给阶段判定。
     *
     * <p>接缝的台账（类表、注入、入口点）是打在同一个进程的 stdout 上的，那是我们<b>唯一</b>
     * 能在启动过程中看到的真实进度；界面不看它，就只能靠猜或者停在假状态。
     */
    private static final class StepTap extends PrintStream {

        private final PrintStream delegate;
        private final java.util.function.Consumer<String> onLine;
        private final StringBuilder pending = new StringBuilder();

        private StepTap(PrintStream delegate, java.util.function.Consumer<String> onLine) {
            super(delegate, true);
            this.delegate = delegate;
            this.onLine = onLine;
        }

        private PrintStream delegate() {
            return delegate;
        }

        @Override
        public void println(String line) {
            delegate.println(line);
            onLine.accept(line);
        }

        @Override
        public void println(Object value) {
            println(String.valueOf(value));
        }

        @Override
        public void write(byte[] buffer, int offset, int length) {
            delegate.write(buffer, offset, length);
            pending.append(new String(buffer, offset, length, StandardCharsets.UTF_8));
            int newline = pending.indexOf(NEWLINE);
            while (newline >= 0) {
                onLine.accept(pending.substring(0, newline));
                pending.delete(0, newline + 1);
                newline = pending.indexOf(NEWLINE);
            }
        }

        @Override
        public void flush() {
            delegate.flush();
        }
    }

    /** 纯代码绘制的背景、旋转弧与进度条。 */
    private static final class PaintPanel extends JPanel {

        private static final long serialVersionUID = 1L;
        private volatile float progress;
        private int angle;
        private final transient javax.swing.Timer timer;

        private PaintPanel() {
            setBackground(new Color(0x14181D));
            setOpaque(true);
            timer = new javax.swing.Timer(60, event -> {
                angle = (angle + 12) % 360;
                repaint();
            });
            timer.start();
        }

        private void setProgress(float value) {
            progress = Math.min(1f, Math.max(0f, value));
        }

        @Override
        protected void paintComponent(Graphics graphics) {
            super.paintComponent(graphics);
            Graphics2D g = (Graphics2D) graphics.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int barTop = getHeight() - BAR_FROM_BOTTOM;
            int barWidth = getWidth() - MARGIN_X * 2;
            g.setColor(new Color(0x1E252D));
            g.fillRoundRect(MARGIN_X, barTop, barWidth, BAR_HEIGHT, 8, 8);
            g.setColor(new Color(0x5FB2F5));
            g.fillRoundRect(MARGIN_X, barTop, (int) (barWidth * progress), BAR_HEIGHT, 8, 8);

            g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x5FB2F5));
            g.draw(new Arc2D.Double(getWidth() - 74, 26, 34, 34, angle, 260, Arc2D.OPEN));
            g.dispose();
        }
    }
}
