package dev.unimute.boot.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;
import java.util.TreeSet;
import java.util.concurrent.locks.LockSupport;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

/**
 * 我们自己的启动界面：MC 起来之前的那一段窗口由我们画，阶段文案与计数都来自真实推进。
 *
 * <p>两条硬要求决定了它的形状：
 * <ol>
 *   <li><b>不许出现方块字</b>：字体按 {@code Microsoft YaHei → SimSun → Dialog} 依次探测，
 *       并逐个验证能不能真的画出中文；一个都画不出就把整份文案换成英文表，而不是硬画中文；</li>
 *   <li><b>无图形环境不许崩</b>：{@link GraphicsEnvironment#isHeadless()} 为真时退化成逐阶段一行日志。</li>
 * </ol>
 *
 * <p>动画全部由 {@link PaintPanel} 用代码绘制（旋转弧 + 进度条），不引用任何图片资源，
 * 因此不存在「资源路径不对就白屏」这种形态。
 */
public final class BootProgress implements AutoCloseable {

    /** 字体回退顺序：先中文优先的系统字体，最后用 AWT 的逻辑字体。 */
    private static final List<String> FONT_PREFERENCE = List.of("Microsoft YaHei", "SimSun", "Dialog");

    /** 用来验证字体有没有中文字形的探针串：覆盖了阶段文案里出现的全部字。 */
    private static final String CJK_PROBE = "读取制品解析元数据转换映与预检字节注入注册事件入口点完成";

    /** 客户端主循环就绪的标志：原版在资源重载完成后由 SoundEngine 打出这一行。 */
    private static final String MAIN_LOOP_MARKER = "Sound engine started";

    /**
     * 证据开关：设了就按真实界面代码离屏渲染一帧到该路径。
     *
     * <p>没有桌面会话的机器上截不到窗口，但这不等于界面没画出来——把面板 paint 到
     * {@code BufferedImage} 走的是同一份字体、同一份文案、同一份绘制代码。
     */
    public static final String DUMP_PROPERTY = "unimute.splash.dump";

    /**
     * 原版窗口出现的标志：客户端创建完 GL 后端之后才有这一行。
     *
     * <p>这一刻起原版的加载覆盖层开始画进度条；我们的窗口必须把它们整个盖住，
     * 否则用户会同时看到两条进度在动——那不是「两段式」，那是两套界面打架。
     */
    private static final String CLIENT_WINDOW_MARKER = "Backend library";

    /** 观察者最多等 240 秒：世界生成慢也不该让窗口永远挡在前面。 */
    private static final long WATCH_TIMEOUT_MS = 240_000L;

    private final SplashText text;
    private final PrintStream out;
    private final JFrame frame;
    private final PaintPanel panel;
    private final JLabel phaseLabel;
    private final JLabel modLabel;
    private final JLabel countLabel;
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
    }

    /**
     * 打开启动界面。无图形环境时返回只打日志的实现。
     *
     * @param version 我们的版本串（例如 {@code Unimute 0.1.0 (1.20.1)}）
     * @param gameDirectory 客户端工作目录：用它下面的 {@code logs/latest.log} 判断主循环何时就绪
     */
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

        JFrame frame = new JFrame(text.get("title"));
        frame.setUndecorated(true);
        frame.setAlwaysOnTop(true);
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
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
        progress.render();
        SwingUtilities.invokeLater(() -> frame.setVisible(true));
        progress.watchMainLoop(gameDirectory);
        return progress;
    }

    /** 无图形环境的实现：逐阶段一行日志。用例也走这里，不依赖显示器。 */
    static BootProgress headless(PrintStream out) {
        return new BootProgress(SplashText.forGlyphs(false), out, null, null, null, null, null);
    }

    /** 推进阶段；{@code total=0} 表示此刻还不知道总数，界面显示 {@code ?}。 */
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
            countLabel.setText(text.get("handled") + " " + handled + " / " + text.get("total") + " "
                    + totalCount);
            panel.setProgress((current.ordinal() + 1) / (float) BootPhase.values().length, countLabel.getFont());
            panel.repaint();
            dumpFrame(panel);
        });
    }

    private void dumpFrame(JPanel panel) {
        String target = System.getProperty(DUMP_PROPERTY);
        if (target == null || target.isBlank()) {
            return;
        }
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(
                Math.max(1, panel.getWidth()), Math.max(1, panel.getHeight()),
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        panel.paint(graphics);
        graphics.dispose();
        Path file = Path.of(target, "splash-" + phase.name() + ".png");
        try {
            Files.createDirectories(file.getParent());
            javax.imageio.ImageIO.write(image, "png", file.toFile());
            out.println("UNIMUTE_PROGRESS splash_dump=" + file);
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("无法写出启动界面帧: " + file, unreadable);
        }
    }

    /** 主循环就绪就把窗口收掉：读 {@code logs/latest.log}，不猜时间。 */
    private void watchMainLoop(Path gameDirectory) {
        Path log = gameDirectory.resolve("logs").resolve("latest.log");
        // 只看本次启动之后写进去的内容：上一轮的 latest.log 里同样有这一行，
        // 不记起点就会「刚开窗就收窗」，看起来像界面没出现过。
        long startOffset = logLength(log);
        Thread watcher = new Thread(() -> {
            long started = System.currentTimeMillis();
            boolean covered = false;
            while (!closed) {
                if (!covered && logContainsSince(log, startOffset, CLIENT_WINDOW_MARKER)) {
                    coverClientWindow();
                    covered = true;
                }
                if (logContainsSince(log, startOffset, MAIN_LOOP_MARKER)) {
                    out.println("UNIMUTE_PROGRESS splash_closed ready=1 timeout=0");
                    close();
                    return;
                }
                if (System.currentTimeMillis() - started > WATCH_TIMEOUT_MS) {
                    out.println("UNIMUTE_PROGRESS splash_closed ready=0 timeout=1");
                    close();
                    return;
                }
                LockSupport.parkNanos(500_000_000L);
            }
        }, "unimute-splash-watch");
        // 读不到日志不是「继续等」而是「这个观察者废了」：报出来并收窗，不把它当成主循环没就绪的证据。
        watcher.setUncaughtExceptionHandler((thread, error) -> {
            out.println("UNIMUTE_PROGRESS watcher_failed=" + error);
            close();
        });
        watcher.setDaemon(true);
        watcher.start();
    }

    /**
     * 铺满屏幕：原版覆盖层只在它自己的窗口里，我们的窗口盖住整屏就不会出现两条进度。
     *
     * <p>只在检测到原版窗口之后调用；在这之前我们的窗口保持居中的小面板，
     * 因为那时候屏幕上只有它。
     */
    private void coverClientWindow() {
        if (frame == null) {
            return;
        }
        java.awt.Rectangle bounds = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getDefaultScreenDevice().getDefaultConfiguration().getBounds();
        SwingUtilities.invokeLater(() -> {
            frame.setBounds(bounds);
            frame.toFront();
            render();
            out.println("UNIMUTE_PROGRESS splash_covered=1 bounds=" + bounds.width + "x" + bounds.height);
        });
    }

    private static long logLength(Path log) {
        try {
            return Files.isRegularFile(log) ? Files.size(log) : 0L;
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("无法读取客户端日志大小: " + log, unreadable);
        }
    }

    private static boolean logContainsSince(Path log, long offset, String marker) {
        if (!Files.isRegularFile(log)) {
            return false;
        }
        try {
            String content = Files.readString(log, StandardCharsets.UTF_8);
            int from = (int) Math.min(offset, content.length());
            return content.substring(from).contains(marker);
        } catch (IOException unreadable) {
            throw new java.io.UncheckedIOException("无法读取客户端日志: " + log, unreadable);
        }
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        if (frame != null) {
            SwingUtilities.invokeLater(() -> {
                frame.setVisible(false);
                frame.dispose();
            });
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
        private final Timer timer;

        private PaintPanel() {
            setBackground(new Color(0x14181D));
            setOpaque(true);
            timer = new Timer("unimute-splash-anim", true);
            timer.schedule(new TimerTask() {
                @Override
                public void run() {
                    angle = (angle + 12) % 360;
                    repaint();
                }
            }, 0, 60);
        }

        private void setProgress(float value, Font ignored) {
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
