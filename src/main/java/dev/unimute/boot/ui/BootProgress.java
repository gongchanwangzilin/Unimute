package dev.unimute.boot.ui;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Arc2D;
import java.awt.BasicStroke;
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

/**
 * 我们自己的启动界面：MC 起来之前那一段由我们画，MC 窗口一出现就退场。
 *
 * <p>这个窗口是<b>过渡形态</b>。最终形态是嵌进主界面的加载动画（由 L4 的注入接管 MC 的加载覆盖层），
 * 所以过渡期的规矩是：<b>小、可关、自动关、不置顶、不挡输入</b>。
 *
 * <p>四条关窗路径缺一不可，因为「关不掉」是缺陷而不是观感问题：
 * <ol>
 *   <li><b>用户关</b>：有标题栏、关闭按钮可用、{@code Alt+F4} 生效（{@code DISPOSE_ON_CLOSE} + 监听器）；</li>
 *   <li><b>硬超时</b>：默认 30 秒（{@value #TIMEOUT_PROPERTY} 可配），到点必关；</li>
 *   <li><b>MC 窗口出现</b>：日志出现 {@code Backend library} 立刻退场，把后面的阶段交给主界面；</li>
 *   <li><b>主循环就绪</b>：日志出现 {@code Sound engine started}（兜底，正常情况下 3 已经先触发）。</li>
 * </ol>
 *
 * <p>日志只看<b>本次启动之后新增</b>的内容。这里有个坑：客户端启动时会重建 {@code logs/latest.log}，
 * 新文件比记录的偏移短——短了就说明换了文件，必须从头读，否则整轮都被过滤掉、窗口永远不收。
 */
public final class BootProgress implements AutoCloseable {

    /** 字体回退顺序：先中文优先的系统字体，最后用 AWT 的逻辑字体。 */
    private static final List<String> FONT_PREFERENCE = List.of("Microsoft YaHei", "SimSun", "Dialog");

    /** 用来验证字体有没有中文字形的探针串：覆盖了阶段文案里出现的全部字。 */
    private static final String CJK_PROBE = "读取制品解析元数据转换映与预检字节注入注册事件入口点完成";

    /** 主循环就绪的标志：原版在资源重载完成后由 SoundEngine 打出这一行。 */
    private static final String MAIN_LOOP_MARKER = "Sound engine started";

    /** 原版窗口出现的标志：客户端建完 GL 后端才有这一行。 */
    private static final String CLIENT_WINDOW_MARKER = "Backend library";

    /** 默认硬超时秒数：过渡窗口不该比这更久地占着屏幕。 */
    private static final long DEFAULT_TIMEOUT_SECONDS = 30L;

    /** 硬超时的配置属性（秒）。 */
    public static final String TIMEOUT_PROPERTY = "unimute.splash.timeout";

    /** 证据开关：设了就按真实界面代码离屏渲染一帧到该目录。 */
    public static final String DUMP_PROPERTY = "unimute.splash.dump";

    private final SplashText text;
    private final PrintStream out;
    private final JFrame frame;
    private final PaintPanel panel;
    private final JLabel phaseLabel;
    private final JLabel modLabel;
    private final JLabel countLabel;
    /** 证据开关在构造时就解析成路径：没设就是"这次不要证据图"，不是"缺了本该有的东西"。 */
    private final Optional<Path> dumpDirectory;
    private volatile BootPhase phase = BootPhase.ARTIFACTS;
    private volatile String modName = "-";
    private volatile int processed;
    private volatile int total;
    private volatile boolean closed;

    private BootProgress(SplashText text, PrintStream out, JFrame frame, PaintPanel panel,
                         JLabel phaseLabel, JLabel modLabel, JLabel countLabel) {
        this.text = text;
        this.out = out;
        this.frame = frame;
        this.panel = panel;
        this.phaseLabel = phaseLabel;
        this.modLabel = modLabel;
        this.countLabel = countLabel;
        this.dumpDirectory = Optional.ofNullable(System.getProperty(DUMP_PROPERTY))
                .filter(value -> !value.isBlank())
                .map(Path::of);
    }

    /** 打开启动界面；无图形环境时返回只打日志的实现。 */
    public static BootProgress open(String version, Path gameDirectory) {
        return open(version, gameDirectory, System.out);
    }

    static BootProgress open(String version, Path gameDirectory, PrintStream out) {
        if (GraphicsEnvironment.isHeadless()) {
            out.println("UNIMUTE_PROGRESS headless=1 version=" + version);
            return headless(out);
        }
        Font font = pickFont();
        SplashText text = SplashText.forGlyphs(font.canDisplayUpTo(CJK_PROBE) == -1);

        JFrame frame = new JFrame(text.get("title") + " " + version);
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.setResizable(false);
        PaintPanel panel = new PaintPanel();
        panel.setLayout(null);
        frame.setContentPane(panel);
        frame.setSize(560, 240);
        frame.setLocationRelativeTo(null);

        JLabel title = new JLabel(version);
        title.setFont(font.deriveFont(Font.BOLD, 22f));
        title.setForeground(new Color(0xE6E6E6));
        title.setBounds(32, 26, 500, 32);
        JLabel phaseLabel = new JLabel();
        phaseLabel.setFont(font.deriveFont(Font.PLAIN, 16f));
        phaseLabel.setForeground(new Color(0x9AD1FF));
        phaseLabel.setBounds(32, 120, 500, 22);
        JLabel modLabel = new JLabel();
        modLabel.setFont(font.deriveFont(Font.PLAIN, 13f));
        modLabel.setForeground(new Color(0xB0B0B0));
        modLabel.setBounds(32, 146, 500, 20);
        JLabel countLabel = new JLabel();
        countLabel.setFont(font.deriveFont(Font.PLAIN, 13f));
        countLabel.setForeground(new Color(0xB0B0B0));
        countLabel.setBounds(32, 168, 500, 20);
        for (JLabel label : List.of(title, phaseLabel, modLabel, countLabel)) {
            panel.add(label);
        }

        BootProgress progress = new BootProgress(text, out, frame, panel, phaseLabel, modLabel, countLabel);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent event) {
                progress.shutdown("user", null);
            }
        });
        Runtime.getRuntime().addShutdownHook(new Thread(() -> progress.shutdown("jvm-exit", null)));
        progress.render();
        SwingUtilities.invokeLater(() -> {
            frame.setAlwaysOnTop(false);
            frame.setVisible(true);
        });
        progress.watch(gameDirectory);
        return progress;
    }

    /** 无图形环境的实现：逐阶段一行日志。用例也走这里，不依赖显示器。 */
    static BootProgress headless(PrintStream out) {
        return new BootProgress(SplashText.forGlyphs(false), out, null, null, null, null, null);
    }

    /** 推进阶段；{@code total=0} 表示没有待处理制品，界面显示 0 而不是占位符。 */
    public void advance(BootPhase next, String mod, int handled, int totalCount) {
        if (closed) {
            return;
        }
        phase = next;
        modName = mod == null || mod.isBlank() ? "-" : mod;
        processed = handled;
        total = totalCount;
        if (frame == null) {
            out.println("UNIMUTE_PROGRESS phase=" + next.name() + " label=" + labelFor(next)
                    + " handled=" + handled + " total=" + totalCount + " mod=" + modName);
            return;
        }
        render();
    }

    /** 阶段文案：中文表可用就用中文，否则英文。 */
    public String labelFor(BootPhase value) {
        return text.chinese() ? value.zhLabel() : value.enLabel();
    }

    private void render() {
        BootPhase current = phase;
        int handled = processed;
        int totalCount = total;
        String mod = modName;
        SwingUtilities.invokeLater(() -> {
            phaseLabel.setText(text.get("phase") + ": " + labelFor(current));
            modLabel.setText(text.get("mod") + ": " + mod);
            countLabel.setText(text.get("handled") + " " + handled + " / " + text.get("total") + " " + totalCount);
            panel.setProgress((current.ordinal() + 1) / (float) BootPhase.values().length);
            panel.repaint();
            dumpFrame(panel);
        });
    }

    /**
     * 观察四条关窗条件。日志只看本次启动之后新增的内容，并且能识别「文件被重建」——
     * 客户端启动时会新建 {@code latest.log}，比旧偏移短，那时候必须从头读。
     */
    private void watch(Path gameDirectory) {
        Path log = gameDirectory.resolve("logs").resolve("latest.log");
        long startOffset = logLength(log);
        long timeoutSeconds = Long.getLong(TIMEOUT_PROPERTY, DEFAULT_TIMEOUT_SECONDS);
        Thread watcher = new Thread(() -> {
            long started = System.currentTimeMillis();
            while (!closed) {
                if (logContainsSince(log, startOffset, CLIENT_WINDOW_MARKER)) {
                    shutdown("client-window", "MC 窗口已出现，把加载交给主界面");
                    return;
                }
                if (logContainsSince(log, startOffset, MAIN_LOOP_MARKER)) {
                    shutdown("main-loop", "主循环就绪");
                    return;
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

    /** 四条关窗路径的唯一出口：打一行证据，然后销毁窗口。 */
    private void shutdown(String reason, String detail) {
        if (closed) {
            return;
        }
        closed = true;
        out.println("UNIMUTE_PROGRESS splash_closed reason=" + reason + (detail == null ? "" : " detail=" + detail));
        if (frame != null) {
            SwingUtilities.invokeLater(() -> {
                frame.setVisible(false);
                frame.dispose();
            });
        }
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
        Path file = directory.resolve("splash-" + phase.name() + ".png");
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
     * 只看本次启动新增的内容。
     *
     * <p>文件比记录的偏移短，说明它被重建过（客户端启动时会新建 latest.log）——这时从头读：
     * 整份新文件都属于本次启动。不这样判，就会把整个启动过程过滤掉，窗口永远等不到收窗条件。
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

    /** 字体探测：按顺序挑第一个「系统里装了且真的能画中文」的字体。 */
    private static Font pickFont() {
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

            g.setColor(new Color(0x1E252D));
            g.fillRoundRect(28, 196, getWidth() - 56, 10, 8, 8);
            g.setColor(new Color(0x5FB2F5));
            g.fillRoundRect(28, 196, (int) ((getWidth() - 56) * progress), 10, 8, 8);

            g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.setColor(new Color(0x5FB2F5));
            g.draw(new Arc2D.Double(getWidth() - 74, 26, 34, 34, angle, 260, Arc2D.OPEN));
            g.dispose();
        }
    }
}
