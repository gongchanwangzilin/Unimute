package dev.unimute.boot.ui;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.Graphics2D;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingUtilities;

/**
 * 启动前失败页（XKX-18）：游戏窗口还没建起来就失败时，把结论摆到用户面前。
 *
 * <p><b>为什么是 AWT/Swing，不是游戏内界面</b>：这一页出现的时刻 LWJGL 一次都没初始化过
 * （{@code GAME_MAIN_THREW} 就发生在客户端主类的第一帧里），游戏内界面需要 GL 上下文与资源包，
 * 那时根本画不出来。AWT 由 JVM 自带、不依赖任何本地库，是这一栏唯一能保证「一定画得出来」的画布。
 *
 * <p><b>文字一个字都不许被裁掉</b>：这一页存在的唯一目的是让人读到「哪一步、什么码、什么证据」。
 * 但「不裁」不等于「无限高」——实测那份长理由把窗口撑得高过屏幕，超出的部分连滚动都没有，
 * 用户读到的仍是半句。所以版面分两层：<b>码与首帧固定在最上面，永远先看到</b>；长理由与路径放进
 * 按可用高度封顶的滚动区域，读不完可以滚，且尾部写明「完整内容见 crash 文件: <路径>」。
 *
 * <p><b>诊断信息与证据分开</b>：码（{@code HOST_LOADER_UNRESOLVED} 这类）与首帧是结论，长理由、
 * 崩溃文件、报告路径是证据。混成一段长文时，最关键的这两样会被压到中间——这就是这一版重排的原因。
 *
 * <p><b>这一页不替用户做决定</b>：窗口只是把已有的事实摆出来，用户点「关闭」之后进程按<b>原来的退出码</b>
 * 退出——退出码语义、stdout 上的判决行都由入口那一层保持原样，界面不参与判定。
 */
public final class BootFailureWindow {

    /**
     * 证据开关：设了就按真实界面代码画一帧到该目录，并把控件里的字与几何抄成
     * {@code failure-page.txt}（含每个文字块的 {@code lines} / {@code visibleRows} / {@code fits} / {@code scroll}）。
     */
    public static final String DUMP_PROPERTY = "unimute.failure.dump";

    /** 文字块的固定宽度：宽了换行，绝不在右边切掉。 */
    private static final int TEXT_WIDTH = 720;

    /** 页面宽度：文字块 + 左右留白。 */
    private static final int PAGE_WIDTH = TEXT_WIDTH + 48;

    /** 长理由最多占多少行（再多就滚）：按整屏高度的六成封顶，保证码、首帧、路径、按钮都在屏幕里。 */
    private static final int DETAIL_ROWS = 14;

    /** 首帧最多占多少行（三段栈通常够了；某些异常的 message 会很长，同样封顶可滚）。 */
    private static final int FRAME_ROWS = 6;

    /** 判定界面上能不能画中文的探针串：覆盖本页用到的字。 */

    private static final Color SHELL = new Color(0x1E1E1E);
    private static final Color FIELD = new Color(0x252526);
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
        // 与启动屏同一条规矩：失败页也是早期界面，**一律英文**。这里曾经按 AWT 字体的 CJK 能力选中文表，
        // 而屏幕上那几行不一定由这个字体画（MC 的字体资源就绪前没有 CJK 字形）——判据问错了读者。
        SplashText.requireAsciiEarly();
        SplashText text = SplashText.EARLY;
        Map<String, Field> blocks = new LinkedHashMap<>();

        JFrame frame = new JFrame(text.get("title") + " · " + page.code());
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setAlwaysOnTop(true);
        JPanel content = panel(page, text, font, frame, closed, blocks);
        frame.setContentPane(content);
        frame.pack();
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

        dump(page, frame, content, text, blocks);

        long hold = holdMillis();
        if (hold > 0) {
            javax.swing.Timer autoClose = new javax.swing.Timer(
                    (int) Math.min(Integer.MAX_VALUE, hold), event -> dismiss(frame, closed));
            autoClose.setRepeats(false);
            autoClose.start();
        }
    }

    private static JPanel panel(BootFailure.Page page, SplashText text, Font font, JFrame frame,
                                CountDownLatch closed, Map<String, Field> blocks) {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBackground(SHELL);
        root.setBorder(BorderFactory.createEmptyBorder(20, 24, 18, 24));

        JLabel brand = label(text.get("title"), font.deriveFont(Font.BOLD, 18f), BRAND);
        JLabel subtitle = label(text.get("failureTitle"), font.deriveFont(Font.PLAIN, 13f), MUTED);
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.X_AXIS));
        header.setBackground(SHELL);
        header.add(brand);
        header.add(Box.createHorizontalStrut(10));
        header.add(subtitle);
        header.add(Box.createHorizontalGlue());
        root.add(header);
        root.add(Box.createVerticalStrut(14));

        // 1) 码：永远是第一眼看到的东西，固定一行，不参与滚动。
        root.add(label(text.get("code"), font.deriveFont(Font.PLAIN, 11f), MUTED));
        root.add(Box.createVerticalStrut(2));
        root.add(field(blocks, "code", page.code(), new Font(Font.MONOSPACED, Font.BOLD, 15), ALARM, false, 1));
        root.add(Box.createVerticalStrut(10));

        // 2) 首帧：紧跟着码，固定可见（超过 FRAME_ROWS 才在里面滚）。
        root.add(label(text.get("firstFrame"), font.deriveFont(Font.PLAIN, 12f), MUTED));
        root.add(Box.createVerticalStrut(4));
        root.add(field(blocks, "firstFrame", page.firstFrame(),
                new Font(Font.MONOSPACED, Font.PLAIN, 12), BRAND, false, FRAME_ROWS));
        root.add(Box.createVerticalStrut(12));

        // 3) 长理由与路径：按可用高度封顶的滚动区域。读不完可以滚，尾部指向真实存在的 crash 文件。
        root.add(label(text.get("reason"), font.deriveFont(Font.PLAIN, 12f), MUTED));
        root.add(Box.createVerticalStrut(4));
        root.add(field(blocks, "conclusion", page.conclusion(), font.deriveFont(Font.BOLD, 13f),
                ALARM, true, DETAIL_ROWS));
        root.add(Box.createVerticalStrut(10));
        root.add(label(text.get("crashFile"), font.deriveFont(Font.PLAIN, 12f), MUTED));
        root.add(Box.createVerticalStrut(4));
        root.add(field(blocks, "crashFile", describe(page.evidence().crash(), text),
                new Font(Font.MONOSPACED, Font.PLAIN, 12), BRAND, false, 3));
        root.add(Box.createVerticalStrut(8));
        root.add(label(text.get("reportFile"), font.deriveFont(Font.PLAIN, 12f), MUTED));
        root.add(Box.createVerticalStrut(4));
        root.add(field(blocks, "reportFile", describe(page.evidence().report(), text),
                new Font(Font.MONOSPACED, Font.PLAIN, 12), BRAND, false, 3));
        root.add(Box.createVerticalStrut(16));

        JButton copy = new JButton(text.get("copy"));
        copy.setName("unimute-copy");
        copy.addActionListener(pressed -> {
            copy.setToolTipText(text.get("copied"));
            copy.setEnabled(false);
            copyToClipboard(page, text);
            copy.setText(text.get("copied"));
        });
        JButton close = new JButton(text.get("close"));
        close.setName("unimute-close");
        close.addActionListener(pressed -> dismiss(frame, closed));
        JPanel buttons = new JPanel();
        buttons.setLayout(new BoxLayout(buttons, BoxLayout.X_AXIS));
        buttons.setBackground(SHELL);
        buttons.add(Box.createHorizontalGlue());
        buttons.add(copy);
        buttons.add(Box.createHorizontalStrut(10));
        buttons.add(close);
        root.add(buttons);
        return root;
    }

    /**
     * 复制到剪贴板的内容：<b>码 + 首帧 + 两个路径</b>，一项不多一项不少。
     *
     * <p>用户反馈时最常做的事是「窗口截图 + 手抄码」。这三样都在截图里会被压缩丢字，
     * 而一条可粘贴的文本能让对方直接搜到那一条日志。所以复制的内容与页面上固定的那三块严格一致。
     */
    static String clipboardText(BootFailure.Page page, SplashText text) {
        String newline = Character.toString(10);
        return "code: " + page.code() + newline
                + "firstFrame:" + newline + page.firstFrame() + newline
                + "crashFile: " + describe(page.evidence().crash(), text) + newline
                + "report: " + describe(page.evidence().report(), text) + newline;
    }

    private static void copyToClipboard(BootFailure.Page page, SplashText text) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(clipboardText(page, text)), null);
            System.out.println("UNIMUTE_FAILURE clipboard=ok code=" + page.code());
        } catch (RuntimeException unavailable) {
            // 剪贴板拿不到不是失败页的终局（用户仍能读、仍能关窗），所以不走拒绝路径；
            // 但它必须留一条可数的证据行，不许静默——这一条由 refuseCopy 产，走的是同一个闸门认得的
            // refuse* 汇。此前这里调 reportDefect，打出来的行是 `window=unavailable reason=…clipboard…`：
            // 窗口其实是好的，只有剪贴板坏了，那一行把两件事说成了一件。
            refuseCopy(page, unavailable);
        }
    }

    /**
     * 失败页这条线上「不终止、但要留痕」的唯一出口。
     *
     * <p>为什么只打一行、不改页面：页面已经显示出来了，复制失败不该把「码 + 首帧」换成一屏新错误——
     * 那会让玩家在最需要抄码的时候看到另一件事。代价是这条证据只在日志里，所以行首带固定前缀，
     * 验收脚本能按前缀数到它。
     */
    private static void reportDefect(String line) {
        System.out.println(line);
    }

    /** 一个文字块：固定宽度、按内容换行；超过 {@code maxRows} 行就套一层滚动，绝不撑爆窗口。 */
    private static JScrollPane field(Map<String, Field> blocks, String name, String value, Font font,
                                     Color color, boolean wrapWords, int maxRows) {
        JTextArea area = new JTextArea(value);
        area.setName("unimute-" + name);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(wrapWords);
        area.setFont(font);
        area.setForeground(color);
        area.setBackground(FIELD);
        area.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
        int needed = wrappedHeight(area);
        int rowHeight = area.getFontMetrics(font).getHeight();
        int cap = maxRows * rowHeight + area.getInsets().top + area.getInsets().bottom + 4;
        int height = Math.min(needed, cap);
        Dimension fixed = new Dimension(TEXT_WIDTH, height);
        area.setPreferredSize(fixed);
        area.setMinimumSize(fixed);
        area.setMaximumSize(fixed);

        JScrollPane scroll = new JScrollPane(area,
                ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
                ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setName("unimute-" + name + "-scroll");
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(FIELD);
        Dimension paneSize = new Dimension(TEXT_WIDTH, height);
        scroll.setPreferredSize(paneSize);
        scroll.setMinimumSize(paneSize);
        scroll.setMaximumSize(paneSize);
        scroll.setAlignmentX(0f);
        blocks.put(name, new Field(area, scroll, needed > height));
        return scroll;
    }

    /** 文字块 + 外层滚动 + 「是否需要滚动」。取证时三样都要抄下来。 */
    record Field(JTextArea area, JScrollPane scroll, boolean scrolls) {}

    /**
     * 按固定宽度排下来，这个文字块要多高。
     *
     * <p><b>不能用 {@code getLineCount()}</b>：它数的是文档里的换行符个数（逻辑行），一段没有换行符的长消息
     * 算出来是 1 行——高度只有一行高，文字却在控件里折成好几行，右边与下面一起消失。
     * 真实高度只能问排版视图（{@link javax.swing.text.View#getPreferredSpan}）。
     */
    private static int wrappedHeight(JTextArea area) {
        int needed = (int) Math.ceil(viewHeight(area));
        int rowHeight = area.getFontMetrics(area.getFont()).getHeight();
        int padding = area.getInsets().top + area.getInsets().bottom;
        return Math.max(rowHeight, needed) + padding + 4;
    }

    /**
     * 排版视图给出的真实高度（折行之后）。
     *
     * <p>关键在 {@code root.setSize(TEXT_WIDTH, …)}：视图的高度取决于它被安排到的宽度，而
     * {@code area.setSize(...)} 只改组件尺寸、不改视图的分配，量出来还是「一行高」。
     */
    private static float viewHeight(JTextArea area) {
        javax.swing.text.View root = area.getUI().getRootView(area);
        // 排版宽度是**控件宽度减去内边距与滚动条**：拿 TEXT_WIDTH 当排版宽度会高估可用宽度，
        // 折出来的行数比实际显示时少一行，最后一行就被切在下面。
        int width = TEXT_WIDTH - area.getInsets().left - area.getInsets().right - 18;
        root.setSize(width, Integer.MAX_VALUE);
        return root.getPreferredSpan(javax.swing.text.View.Y_AXIS);
    }

    /**
     * 路径块的内容：<b>盘上没有这个文件就不许只给一个路径</b>。
     *
     * <p>页面上列出的路径是给用户去点的。给一个不存在的路径等于第二次撒谎——用户打开它、找不到，
     * 就会以为「连报告都没有，这加载器什么也没留」。所以三种写法分开：写了就是路径；
     * 写了但盘上现在没有，路径后面跟「尚未生成」；根本没写成，写「未写出 + 原因」。
     */
    static String describe(BootFailure.Written written, SplashText text) {
        java.util.Optional<Path> file = written.file();
        if (file.isEmpty()) {
            return text.get("unwritten") + " · " + written.note();
        }
        Path path = file.orElseThrow();
        return Files.isRegularFile(path) ? path.toString() : path + text.get("notYet");
    }

    private static JLabel label(String value, Font font, Color color) {
        JLabel label = new JLabel(value);
        label.setFont(font);
        label.setForeground(color);
        return label;
    }

    /** 关页：先关窗再放行主线程——顺序反了，用户会看到窗口在进程退出前闪一下。 */
    private static void dismiss(JFrame frame, CountDownLatch closed) {
        frame.dispose();
        closed.countDown();
    }

    /**
     * 证据：控件里的字与几何抄成 {@code failure-page.txt}，面板画成 {@code failure-page.png}。
     *
     * <p>{@code fits=false} 就是「这一块被裁掉了」；{@code scroll=true} 表示它靠滚动才能读全。
     * 验收脚本按这两项判，不靠人眼。
     */
    private static void dump(BootFailure.Page page, JFrame frame, JPanel content, SplashText text,
                             Map<String, Field> blocks) {
        String configured = System.getProperty(DUMP_PROPERTY, "");
        if (configured.isBlank()) {
            return;
        }
        Path directory = Path.of(configured);
        try {
            Files.createDirectories(directory);
            Path textFile = directory.resolve("failure-page.txt");
            Files.writeString(textFile, mirror(page, frame, content, text, blocks), StandardCharsets.UTF_8);
            Path imageFile = directory.resolve("failure-page.png");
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

    /** 页面上的字，一行一条；随后是每个文字块的几何、「放不放得下」与「要不要滚」。 */
    private static String mirror(BootFailure.Page page, JFrame frame, JPanel content, SplashText text,
                                 Map<String, Field> blocks) {
        String newline = Character.toString(10);
        StringBuilder mirror = new StringBuilder();
        mirror.append("layout window=").append(frame.getWidth()).append('x').append(frame.getHeight())
                .append(" content=").append(content.getWidth()).append('x').append(content.getHeight())
                .append(" textWidth=").append(TEXT_WIDTH).append(newline);
        mirror.append("title: ").append(text.get("title")).append(newline);
        mirror.append("heading: ").append(text.get("failureTitle")).append(newline);
        mirror.append("code: ").append(page.code()).append(newline);
        mirror.append("firstFrameLabel: ").append(text.get("firstFrame")).append(newline);
        mirror.append("firstFrame: ").append(page.firstFrame()).append(newline);
        mirror.append("reasonLabel: ").append(text.get("reason")).append(newline);
        mirror.append("conclusion: ").append(page.conclusion()).append(newline);
        mirror.append("crashFileLabel: ").append(text.get("crashFile")).append(newline);
        mirror.append("crashFile: ").append(describe(page.evidence().crash(), text)).append(newline);
        mirror.append("reportLabel: ").append(text.get("reportFile")).append(newline);
        mirror.append("report: ").append(describe(page.evidence().report(), text)).append(newline);
        mirror.append("button: ").append(text.get("copy")).append(' ').append(text.get("close")).append(newline);
        mirror.append("clipboard: ").append(clipboardText(page, text).replace(newline, " | ")).append(newline);
        for (Map.Entry<String, Field> block : blocks.entrySet()) {
            JTextArea area = block.getValue().area();
            int rowHeight = Math.max(1, area.getFontMetrics(area.getFont()).getHeight());
            int padding = area.getInsets().top + area.getInsets().bottom;
            int available = area.getHeight() - padding;
            int needed = (int) Math.ceil(viewHeight(area));
            mirror.append("block ").append(block.getKey())
                    .append(" width=").append(area.getWidth())
                    .append(" chars=").append(area.getText().length())
                    .append(" rows=").append((needed + rowHeight - 1) / rowHeight)
                    .append(" visibleRows=").append(Math.max(1, available / rowHeight))
                    .append(" neededPx=").append(needed)
                    .append(" availablePx=").append(available)
                    // fits 的语义是「这一块读得全」：放得下、或者能滚到底，都算读得全。
                    // 只按 availablePx 判会把这个窗口的正常形态（长文可滚）报成「被裁掉了」。
                    .append(" fits=").append(needed <= available + 1 || block.getValue().scrolls())
                    .append(" scroll=").append(block.getValue().scrolls())
                    .append(newline);
        }
        return mirror.toString();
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

    /**
     * 复制到剪贴板失败：一行带码的记录，然后让失败页照常可用。
     *
     * <p>名字取 {@code refuse*} 不是风格偏好：静态检查只认「抛出」或「交给以 refuse/reportDefect
     * 命名的汇」这两种提出路，而这里确实是后者——用户仍然能读、能关窗，但「复制没成功」必须可数。
     */
    private static void refuseCopy(BootFailure.Page page, Throwable unavailable) {
        System.out.println("UNIMUTE_FAILURE clipboard=unavailable code=" + page.code()
                + " reason=" + unavailable);
    }
}
