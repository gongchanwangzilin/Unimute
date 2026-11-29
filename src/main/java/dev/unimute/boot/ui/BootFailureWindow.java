package dev.unimute.boot.ui;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;

/**
 * 启动前失败页（XKX-18）：游戏窗口还没建起来就失败时，把结论摆到用户面前。
 *
 * <p><b>为什么是 AWT/Swing，不是游戏内界面</b>：这一页出现的时刻 LWJGL 一次都没初始化过
 * （{@code GAME_MAIN_THREW} 就发生在客户端主类的第一帧里），游戏内界面需要 GL 上下文与资源包，
 * 那时根本画不出来。AWT 由 JVM 自带、不依赖任何本地库，是这一栏唯一能保证「一定画得出来」的画布。
 * 真正进了游戏之后的崩溃页归宿主那一栏，这一页只负责画不到那一步的终局。
 *
 * <p><b>这一页不替用户做决定</b>：窗口只是把已有的事实摆出来，用户点「关闭」之后进程按<b>原来的退出码</b>
 * 退出——退出码语义、stdout 上的判决行都由 {@link BootFailure} 与入口那一层保持原样，界面不参与判定。
 *
 * <p>两个模式：默认等用户关；设了 {@value BootFailure#HOLD_PROPERTY} 就自动关（脚本跑证据用）。
 * 无头环境不画——证据已经在盘上，画不出来不是缺陷，是这台机器没有屏幕。
 */
public final class BootFailureWindow {

    /** 判定界面上能不能画中文的探针串：覆盖本页用到的字。 */
    private static final String CJK_PROBE = "启动失败加载器崩溃关闭崩溃文件报告首帧未写出模组宿主";

    /**
     * 证据开关：设了就按真实界面代码画一帧到该目录，并把控件里的字抄成 {@code failure-page.txt}。
     *
     * <p>为什么要它：这一页是给眼睛看的，而验收机器可能没有合适的窗口抓取手段（本机实测
     * {@code PrintWindow} 只能拿到一帧与桌面合成有关的像素）。抄下控件里的字，等于把「用户到底会看到什么」
     * 变成可以 diff 的东西——一条结论、首帧、两个路径、一个按钮，缺哪个都读得出来。
     */
    public static final String DUMP_PROPERTY = "unimute.failure.dump";

    /** 页面宽度：够放一行结论与两个完整路径（路径可横向滚动）。 */
    private static final int PAGE_WIDTH = 760;

    /** 首帧区域的可见高度（像素）：三行。 */
    private static final int FRAME_HEIGHT = 74;

    private static final Color BRAND = new Color(0xE6E6E6);
    private static final Color MUTED = new Color(0xB0B0B0);
    private static final Color ALARM = new Color(0xFF8A80);

    private BootFailureWindow() {}

    /** 这台机器能不能画出来。 */
    public static boolean showable() {
        return !GraphicsEnvironment.isHeadless();
    }

    /** 摆到用户面前并等它被关掉；关掉之后调用方按原退出码退出。 */
    public static void show(BootFailure.Page page) {
        CountDownLatch closed = new CountDownLatch(1);
        if (!open(page, closed)) {
            return;
        }
        await(closed);
    }

    private static boolean open(BootFailure.Page page, CountDownLatch closed) {
        try {
            SwingUtilities.invokeAndWait(() -> present(page, closed));
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等失败页显示时被中断", interrupted);
        } catch (java.lang.reflect.InvocationTargetException | RuntimeException | java.awt.AWTError broken) {
            reportDefect("失败页画不出来，证据只在盘上", broken);
            return false;
        }
    }

    private static void await(CountDownLatch closed) {
        try {
            closed.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等用户关掉失败页时被中断", interrupted);
        }
    }

    private static void present(BootFailure.Page page, CountDownLatch closed) {
        Font font = BootProgress.pickFont();
        SplashText text = SplashText.forGlyphs(font.canDisplayUpTo(CJK_PROBE) == -1);

        JFrame frame = new JFrame(text.get("title"));
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setAlwaysOnTop(true);
        JPanel content = panel(page, text, font, frame, closed);
        frame.setContentPane(content);
        frame.pack();
        dump(page, content, text);
        frame.setMinimumSize(new Dimension(PAGE_WIDTH, frame.getHeight()));
        frame.setLocationRelativeTo(null);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent closing) {
                dismiss(frame, closed);
            }
        });
        frame.setVisible(true);
        frame.toFront();

        long hold = holdMillis();
        if (hold > 0) {
            javax.swing.Timer autoClose = new javax.swing.Timer(
                    (int) Math.min(Integer.MAX_VALUE, hold), event -> dismiss(frame, closed));
            autoClose.setRepeats(false);
            autoClose.start();
        }
    }

    private static JPanel panel(BootFailure.Page page, SplashText text, Font font,
                                JFrame frame, CountDownLatch closed) {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBackground(new Color(0x1E1E1E));
        root.setBorder(BorderFactory.createEmptyBorder(20, 24, 18, 24));

        JLabel brand = new JLabel(text.get("title"));
        brand.setFont(font.deriveFont(Font.BOLD, 18f));
        brand.setForeground(BRAND);
        JLabel subtitle = new JLabel(text.get("failureTitle"));
        subtitle.setFont(font.deriveFont(Font.PLAIN, 13f));
        subtitle.setForeground(MUTED);
        root.add(row(brand, subtitle));
        root.add(Box.createVerticalStrut(14));

        JTextArea conclusion = area(page.conclusion(), font.deriveFont(Font.BOLD, 14f), ALARM, 3);
        conclusion.setName("unimute-conclusion");
        root.add(conclusion);
        root.add(Box.createVerticalStrut(12));

        JLabel frameLabel = label(text.get("firstFrame"), font.deriveFont(Font.PLAIN, 12f), MUTED);
        root.add(frameLabel);
        root.add(Box.createVerticalStrut(4));
        JTextArea firstFrame = area(page.firstFrame(), new Font(Font.MONOSPACED, Font.PLAIN, 12),
                BRAND, 4);
        firstFrame.setMinimumSize(new Dimension(PAGE_WIDTH - 48, FRAME_HEIGHT));
        firstFrame.setMaximumSize(new Dimension(Integer.MAX_VALUE, FRAME_HEIGHT));
        firstFrame.setName("unimute-first-frame");
        root.add(firstFrame);
        root.add(Box.createVerticalStrut(14));

        root.add(pathRow(text.get("crashFile"), page.evidence().crash(), text, font));
        root.add(Box.createVerticalStrut(6));
        root.add(pathRow(text.get("reportFile"), page.evidence().report(), text, font));
        root.add(Box.createVerticalStrut(18));

        JButton close = new JButton(text.get("close"));
        close.setName("unimute-close");
        close.addActionListener(pressed -> dismiss(frame, closed));
        JPanel buttons = new JPanel();
        buttons.setLayout(new BoxLayout(buttons, BoxLayout.X_AXIS));
        buttons.setBackground(new Color(0x1E1E1E));
        buttons.add(Box.createHorizontalGlue());
        buttons.add(close);
        root.add(buttons);
        return root;
    }

    private static JPanel row(JLabel first, JLabel second) {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setBackground(new Color(0x1E1E1E));
        row.add(first);
        row.add(Box.createHorizontalStrut(10));
        row.add(second);
        row.add(Box.createHorizontalGlue());
        return row;
    }

    /**
     * 一个路径一行：路径本身可选中可复制（用户要把它发给别人），写失败的那一格显示原因而不是空白。
     */
    private static JPanel pathRow(String label, BootFailure.Written written, SplashText text, Font font) {
        JPanel row = new JPanel();
        row.setLayout(new BoxLayout(row, BoxLayout.X_AXIS));
        row.setBackground(new Color(0x1E1E1E));
        JLabel name = label(label, font.deriveFont(Font.PLAIN, 12f), MUTED);
        name.setPreferredSize(new Dimension(72, 20));
        JTextField value = new JTextField(written.file().map(Path::toString)
                .orElse(text.get("unwritten") + " · " + written.note()));
        value.setEditable(false);
        value.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        value.setBackground(new Color(0x1E1E1E));
        value.setForeground(written.file().isPresent() ? BRAND : ALARM);
        value.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        value.setToolTipText(written.note().isEmpty() ? value.getText() : written.note());
        value.setMaximumSize(new Dimension(Integer.MAX_VALUE, 22));
        row.add(name);
        row.add(value);
        return row;
    }

    private static JLabel label(String value, Font font, Color color) {
        JLabel label = new JLabel(value);
        label.setFont(font);
        label.setForeground(color);
        return label;
    }

    /** 只读文本区：自动换行、可选中、不抢焦点背景。 */
    private static JTextArea area(String value, Font font, Color color, int rows) {
        JTextArea area = new JTextArea(value, rows, 40);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(font);
        area.setForeground(color);
        area.setBackground(new Color(0x252526));
        area.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        return area;
    }

    /** 关页：先关窗再放行主线程——顺序反了，用户会看到窗口在进程退出前闪一下。 */
    private static void dismiss(JFrame frame, CountDownLatch closed) {
        frame.dispose();
        closed.countDown();
    }

    /**
     * 证据：控件里的字抄成 {@code failure-page.txt}，面板画成 {@code failure-page.png}。
     *
     * <p>只在设了 {@value #DUMP_PROPERTY} 时执行；写不成是缺陷，不是可忽略的小事，所以原因打到 stdout。
     */
    private static void dump(BootFailure.Page page, JPanel content, SplashText text) {
        String configured = System.getProperty(DUMP_PROPERTY, "");
        if (configured.isBlank()) {
            return;
        }
        java.nio.file.Path directory = java.nio.file.Path.of(configured);
        try {
            Files.createDirectories(directory);
            java.nio.file.Path textFile = directory.resolve("failure-page.txt");
            Files.writeString(textFile, mirror(page, text), StandardCharsets.UTF_8);
            java.nio.file.Path imageFile = directory.resolve("failure-page.png");
            BufferedImage image = new BufferedImage(
                    Math.max(1, content.getWidth()), Math.max(1, content.getHeight()),
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            content.paint(graphics);
            graphics.dispose();
            javax.imageio.ImageIO.write(image, "png", imageFile.toFile());
            System.out.println("UNIMUTE_FAILURE dump=" + textFile + " image=" + imageFile);
        } catch (IOException unwritable) {
            reportDefect("失败页证据写不出来: " + directory + " · " + unwritable, unwritable);
        }
    }

    /** 页面上的字，一行一条：结论、首帧、崩溃文件、报告、按钮。 */
    private static String mirror(BootFailure.Page page, SplashText text) {
        String newline = Character.toString(10);
        return "title: " + text.get("title") + newline
                + "heading: " + text.get("failureTitle") + newline
                + "conclusion: " + page.conclusion() + newline
                + "firstFrameLabel: " + text.get("firstFrame") + newline
                + "firstFrame: " + page.firstFrame() + newline
                + "crashFileLabel: " + text.get("crashFile") + newline
                + "crashFile: " + page.evidence().crash().file().map(Path::toString)
                        .orElse(text.get("unwritten") + " · " + page.evidence().crash().note()) + newline
                + "reportLabel: " + text.get("reportFile") + newline
                + "report: " + page.evidence().report().file().map(Path::toString)
                        .orElse(text.get("unwritten") + " · " + page.evidence().report().note()) + newline
                + "button: " + text.get("close") + newline;
    }

    /** 自动关页的时长；读不懂就照旧等用户，并把「读不懂」打出来。 */
    private static long holdMillis() {
        String configured = System.getProperty(BootFailure.HOLD_PROPERTY, "");
        if (configured.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(configured.strip());
        } catch (NumberFormatException unreadable) {
            reportDefect("自动关页的时长读不懂，改等用户关闭", unreadable);
            return 0L;
        }
    }

    /** 画不出来时的唯一出口：证据已在盘上，把结论再念一遍，不留静默的空白。 */
    private static void reportDefect(String reason, Throwable cause) {
        System.out.println("UNIMUTE_FAILURE window=unavailable reason=" + reason + " · " + cause);
        System.out.flush();
    }
}
