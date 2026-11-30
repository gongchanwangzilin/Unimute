package dev.unimute.boot.launchchoice;

import dev.unimute.boot.ui.SplashText;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.GraphicsEnvironment;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JRootPane;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;

/**
 * 启动前的选择窗：把模型排好的 ASCII 行摆到玩家面前，把按键换成一个<b>下标</b>。
 *
 * <h2>为什么这里一个仲裁类型都不 import</h2>
 *
 * <p>这一层只认识三样东西——<b>标题、已经排好的行、选项个数</b>。判定、闭包、指纹全在
 * {@code host/arbitration/**} 里，它们进不来这里：界面代码一旦吃模型，界面就能替模型做决定，
 * 「玩家没选就停在那儿等」那条规矩就守不住了。它返回的是一个纯整数，<b>自己不产生任何决定</b>。
 *
 * <h2>为什么是 AWT/Swing，不是游戏内界面</h2>
 *
 * <p>这一问出现在装载之前——GL 上下文与资源包都还没有，游戏内界面那时画不出来。AWT 由 JVM 自带，
 * 是这个时刻唯一保证画得出来的画布，与失败页（{@code BootFailureWindow}）同一条理由。
 *
 * <h2>返回值的三种形态，一个默认值都没有</h2>
 *
 * <ul>
 *   <li>{@code 0..optionCount-1}：玩家按了回车，这是选中的下标；</li>
 *   <li>{@link #NO_DECISION}：玩家关窗或按 Esc —— <b>调用方必须按「没选」拒绝装载并停</b>；
 *       这里绝不替他挑一边，也不返回一个「看起来像选了」的 0；</li>
 *   <li>抛 {@link IllegalStateException}（带 {@link #UI_LAUNCH_CHOICE_UNAVAILABLE}）：
 *       没有图形环境、窗建不出来、等人时被中断 —— 同样是「问不了玩家」，同样拒绝装载。</li>
 * </ul>
 *
 * <h2>选项行怎么认出来的</h2>
 *
 * <p>模型 {@code LaunchChoiceScreen#render(int)} 给每个选项行加三字符前缀：选中的是 {@code " > "}，
 * 其余是 {@code "   "}。这个窗按这两条前缀找出选项行（条数必须与 {@code optionCount} 一致），
 * 移动时只<b>换前缀</b>、不动标签文字——所以屏幕上每一个字都来自模型，这里一个字都没编。
 * 前缀改了要一起改这里；认不出正好 {@code optionCount} 行就当场抛，<b>不猜</b>。
 *
 * <h2>自证</h2>
 *
 * <p>{@code -Dunimute.launchchoice.script=down,enter} 按顺序喂按键（走真实的键绑定，
 * 不直接调动作）；{@code -Dunimute.launchchoice.dump=<目录>} 把窗口画成 png、把行与选中项抄成 txt。
 * 两项都只为验收服务，产品路径不依赖它们。
 */
public final class LaunchChoiceWindow {

    /**
     * 没有图形环境 / 窗建不出来 / 等人时被中断：<b>问不了玩家</b>，调用方按「没选」拒绝装载。
     *
     * <p>待登记：主导者已派 主 把它和 {@code UI_LOAD_REPORT_UNREADABLE}、{@code UI_EARLY_TEXT_NOT_ASCII}
     * 同批登记进 {@code failure/HostCodes}。落地之后这里改成引用 {@code HostCodes} 的那个常量并删掉本地定义，
     * 否则同一个串会有两处定义——今天已经在 {@code UI_LOAD_REPORT_UNAVAILABLE} 上栽过一次。
     */
    public static final String UI_LAUNCH_CHOICE_UNAVAILABLE = "UI_LAUNCH_CHOICE_UNAVAILABLE";

    /** 玩家没做选择（关窗 / Esc）。不是失败，是「停在那儿等」的那个状态本身。 */
    public static final int NO_DECISION = -1;

    /**
     * 建议的排字宽度：与模型的窄栏退化阈值（60）留足余量，两栏并排在这个宽度里不会挤。
     * 调用方按这个宽度调 {@code render(width)}，这里按行宽配窗口。
     */
    public static final int RENDER_WIDTH = 96;

    /** 按键脚本（自证用）：逗号分隔的 {@code up/down/enter/cancel}。 */
    public static final String SCRIPT_PROPERTY = "unimute.launchchoice.script";

    /** 窗口证据目录（自证用）：写出 {@code launchchoice-page.png} 与 {@code launchchoice-page.txt}。 */
    public static final String DUMP_PROPERTY = "unimute.launchchoice.dump";

    private static final String SELECTED_MARKER = " > ";
    private static final String PLAIN_MARKER = "   ";

    private static final Color SHELL = new Color(0x1E1E1E);
    private static final Color BRAND = new Color(0xE6E6E6);
    private static final Color PICKED = new Color(0x3A4A2E);
    private static final Color PICKED_TEXT = new Color(0xFFF7C0);

    private static final int PADDING = 18;
    private static final int SCRIPT_STEP_MILLIS = 60;

    private LaunchChoiceWindow() {}

    /**
     * 摆出选择窗并<b>阻塞</b>到玩家给出结果或关窗。
     *
     * @param title      窗口标题（由调用方给，这里不拼）
     * @param lines      已经排好的 ASCII 行，{@code LaunchChoiceScreen#render(int)} 的原样输出
     * @param optionCount 选项个数，必须与行里的选项行条数一致
     * @return 选中的下标，或 {@link #NO_DECISION}（玩家没选）
     * @throws IllegalStateException 没有图形环境 / 窗建不出来 / 被中断，带 {@link #UI_LAUNCH_CHOICE_UNAVAILABLE}
     * @throws IllegalArgumentException 行是空的、选项个数 < 1、或认不出正好 {@code optionCount} 条选项行
     */
    public static int ask(String title, List<String> lines, int optionCount) {
        List<String> rows = List.copyOf(lines);
        if (optionCount < 1) {
            throw new IllegalArgumentException("选项个数必须 ≥ 1，收到 " + optionCount + "（" + title + "）");
        }
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("选择界面的行是空的（" + title + "）：没有任何东西可显示，不许画个空窗让玩家按回车");
        }
        SplashText.requireAscii("launch-choice 标题", title);
        for (int index = 0; index < rows.size(); index++) {
            SplashText.requireAscii("launch-choice 第 " + (index + 1) + " 行", rows.get(index));
        }
        List<Integer> optionRows = optionRows(rows, optionCount);
        if (GraphicsEnvironment.isHeadless()) {
            throw unavailable("没有图形环境（headless）", null);
        }

        AtomicInteger chosen = new AtomicInteger(NO_DECISION);
        CountDownLatch closed = new CountDownLatch(1);
        try {
            SwingUtilities.invokeAndWait(() -> present(title, rows, optionRows, chosen, closed));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable("等玩家做选择时被中断", interrupted);
        } catch (java.lang.reflect.InvocationTargetException | RuntimeException | java.awt.AWTError broken) {
            throw unavailable("选择窗建不出来", broken);
        }
        await(closed);

        int decided = chosen.get();
        if (decided == NO_DECISION) {
            System.out.println("UNIMUTE_LAUNCH_CHOICE result=cancelled options=" + optionCount);
        } else {
            System.out.println("UNIMUTE_LAUNCH_CHOICE result=selected index=" + decided + " options=" + optionCount);
        }
        System.out.flush();
        return decided;
    }

    /**
     * 按模型的三字符前缀找出选项行。
     *
     * <p>条数不符就抛：这说明调用方给我的行不是 {@code LaunchChoiceScreen#render(int)} 的形态
     * （或那个格式变了）。宁可不画，也不许按猜出来的位置高亮——高亮错了，玩家按回车选的是另一个选项。
     */
    private static List<Integer> optionRows(List<String> rows, int optionCount) {
        List<Integer> found = new ArrayList<>();
        for (int index = 0; index < rows.size(); index++) {
            String row = rows.get(index);
            if (row.startsWith(SELECTED_MARKER) || row.startsWith(PLAIN_MARKER)) {
                found.add(index);
            }
        }
        if (found.size() != optionCount) {
            throw new IllegalArgumentException("选项行数对不上：按前缀「" + SELECTED_MARKER + "」「" + PLAIN_MARKER
                    + "」找到 " + found.size() + " 行，调用方说 " + optionCount + " 个选项。"
                    + "这两条前缀是 LaunchChoiceScreen#render 的格式，改格式要一起改这里。");
        }
        return List.copyOf(found);
    }

    private static void present(String title, List<String> rows, List<Integer> optionRows,
                                AtomicInteger chosen, CountDownLatch closed) {
        Font font = new Font(Font.MONOSPACED, Font.PLAIN, 13);
        ChoiceFrame frame = new ChoiceFrame(title);
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setAlwaysOnTop(true);
        frame.setResizable(false);

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(SHELL);
        content.setBorder(BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING));
        List<JLabel> labels = new ArrayList<>();
        for (String row : rows) {
            JLabel label = new JLabel(row);
            label.setFont(font);
            label.setForeground(BRAND);
            label.setOpaque(true);
            label.setBackground(SHELL);
            labels.add(label);
            content.add(label);
        }

        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(SHELL);
        frame.setContentPane(scroll);

        int[] selected = {0};
        paintSelection(labels, optionRows, selected[0]);
        Runnable snapshot = () -> dump(title, rows, optionRows, selected[0], frame, content);

        bind(frame, "unimute-choice-up", KeyEvent.VK_UP, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                selected[0] = Math.floorMod(selected[0] - 1, optionRows.size());
                paintSelection(labels, optionRows, selected[0]);
            }
        });
        bind(frame, "unimute-choice-down", KeyEvent.VK_DOWN, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                selected[0] = Math.floorMod(selected[0] + 1, optionRows.size());
                paintSelection(labels, optionRows, selected[0]);
            }
        });
        bind(frame, "unimute-choice-confirm", KeyEvent.VK_ENTER, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                decide(chosen, selected[0], frame, closed, snapshot);
            }
        });
        bind(frame, "unimute-choice-cancel", KeyEvent.VK_ESCAPE, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                decide(chosen, NO_DECISION, frame, closed, snapshot);
            }
        });
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent closing) {
                decide(chosen, NO_DECISION, frame, closed, snapshot);
            }
        });

        frame.pack();
        capHeight(frame);
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        frame.toFront();

        playScript(frame.keys());
    }

    /** 把选中行的前缀换成 {@code " > "}、其余换回 {@code "   "}；标签文字一个字不动。 */
    private static void paintSelection(List<JLabel> labels, List<Integer> optionRows, int selected) {
        for (int index = 0; index < optionRows.size(); index++) {
            JLabel label = labels.get(optionRows.get(index));
            String text = label.getText();
            String body = text.substring(3);
            boolean picked = index == selected;
            label.setText((picked ? SELECTED_MARKER : PLAIN_MARKER) + body);
            label.setBackground(picked ? PICKED : SHELL);
            label.setForeground(picked ? PICKED_TEXT : BRAND);
        }
    }

    private static void bind(JFrame frame, String name, int keyCode, AbstractAction action) {
        JRootPane root = frame.getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(keyCode, 0), name);
        root.getActionMap().put(name, action);
    }

    /** 高过屏幕谁都读不全：按屏幕可用高度的八成封顶，多出来的靠滚动，不切字。 */
    private static void capHeight(JFrame frame) {
        int available = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .getMaximumWindowBounds().height;
        int limit = Math.max(240, (int) (available * 0.8));
        if (frame.getHeight() > limit) {
            frame.setPreferredSize(new Dimension(frame.getWidth(), limit));
            frame.pack();
        }
    }

    private static void await(CountDownLatch closed) {
        try {
            closed.await();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw unavailable("等玩家关掉选择窗时被中断", interrupted);
        }
    }

    /**
     * 一次选择只认第一次：脚本连点时，回车之后那个 Esc 不许把已经交出去的下标改成「没选」。
     *
     * <p>{@code compareAndSet} 同时承担了「判重」与「定值」，所以「谁赢」不取决于按键到达的时机。
     */
    private static void decide(AtomicInteger chosen, int value, JFrame frame, CountDownLatch closed,
                               Runnable snapshot) {
        if (!chosen.compareAndSet(NO_DECISION, value)) {
            return;
        }
        snapshot.run();
        dismiss(frame, closed);
    }

    /** 先关窗再放行调用线程——顺序反了，玩家会看到窗口在装载开始时闪一下。 */
    private static void dismiss(JFrame frame, CountDownLatch closed) {
        frame.dispose();
        closed.countDown();
    }

    /** 问不了玩家的唯一出口：带码抛出，绝不返回一个「看起来像选了」的值。 */
    private static IllegalStateException unavailable(String reason, Throwable cause) {
        System.out.println("UNIMUTE_LAUNCH_CHOICE result=unavailable code=" + UI_LAUNCH_CHOICE_UNAVAILABLE
                + " reason=" + reason + (cause == null ? "" : " · " + cause));
        System.out.flush();
        return cause == null
                ? new IllegalStateException(UI_LAUNCH_CHOICE_UNAVAILABLE + ": " + reason)
                : new IllegalStateException(UI_LAUNCH_CHOICE_UNAVAILABLE + ": " + reason, cause);
    }

    /**
     * 按键脚本：走真实的键绑定（{@code processKeyBinding}），不直接调动作方法。
     *
     * <p>直接调动作只能证明「那个方法能跑」，证明不了「按这个键会到那个方法」——而后者才是玩家按下的东西。
     */
    private static void playScript(KeyPane pane) {
        String configured = System.getProperty(SCRIPT_PROPERTY, "");
        if (configured.isBlank()) {
            return;
        }
        List<Integer> keys = new ArrayList<>();
        for (String token : configured.split(",")) {
            String name = token.strip();
            if (!name.isEmpty()) {
                keys.add(keyCode(name));
            }
        }
        int[] next = {0};
        javax.swing.Timer timer = new javax.swing.Timer(SCRIPT_STEP_MILLIS, event -> {
            if (next[0] >= keys.size()) {
                ((javax.swing.Timer) event.getSource()).stop();
                return;
            }
            press(pane, keys.get(next[0]++));
        });
        timer.start();
    }

    private static int keyCode(String name) {
        return switch (name) {
            case "up" -> KeyEvent.VK_UP;
            case "down" -> KeyEvent.VK_DOWN;
            case "enter" -> KeyEvent.VK_ENTER;
            case "cancel", "esc" -> KeyEvent.VK_ESCAPE;
            default -> throw new IllegalArgumentException("按键脚本里不认识的动作：" + name + "（只认 up/down/enter/cancel）");
        };
    }

    private static void press(KeyPane pane, int keyCode) {
        KeyStroke stroke = KeyStroke.getKeyStroke(keyCode, 0);
        KeyEvent event = new KeyEvent(pane, KeyEvent.KEY_PRESSED, System.nanoTime() / 1_000_000L, 0,
                keyCode, KeyEvent.CHAR_UNDEFINED);
        if (!pane.fire(stroke, event)) {
            reportDefect("按键脚本的 " + keyCode + " 没有绑到任何动作", null);
        }
    }

    /**
     * 根面板，只为一个原因存在：{@code processKeyBinding} 是 protected，脚本要证明「按这个键会到那个动作」，
     * 就必须走真实的 InputMap/ActionMap 解析，而不是直接调动作方法。
     */
    private static final class KeyPane extends JRootPane {

        private static final long serialVersionUID = 1L;

        boolean fire(KeyStroke stroke, KeyEvent event) {
            return processKeyBinding(stroke, event, WHEN_IN_FOCUSED_WINDOW, true);
        }
    }

    /** 带自定义根面板的窗口：{@code createRootPane()} 是这条链上唯一一个 protected 但可覆写的挂点。 */
    private static final class ChoiceFrame extends JFrame {

        private static final long serialVersionUID = 1L;

        ChoiceFrame(String title) {
            super(title);
        }

        @Override
        protected JRootPane createRootPane() {
            return new KeyPane();
        }

        KeyPane keys() {
            return (KeyPane) getRootPane();
        }
    }

    /** 窗口证据：png 给人看，txt 给脚本判（逐行 + 选中下标）。 */
    private static void dump(String title, List<String> rows, List<Integer> optionRows, int selected,
                             JFrame frame, JPanel content) {
        String configured = System.getProperty(DUMP_PROPERTY, "");
        if (configured.isBlank()) {
            return;
        }
        Path directory = Path.of(configured);
        try {
            Files.createDirectories(directory);
            StringBuilder mirror = new StringBuilder();
            mirror.append("title: ").append(title).append('\n');
            mirror.append("options: ").append(optionRows.size()).append(" selected=").append(selected).append('\n');
            for (int index = 0; index < rows.size(); index++) {
                mirror.append("row ").append(index).append(": ").append(rows.get(index)).append('\n');
            }
            Path textFile = directory.resolve("launchchoice-page.txt");
            Files.writeString(textFile, mirror.toString(), StandardCharsets.UTF_8);
            Path imageFile = directory.resolve("launchchoice-page.png");
            BufferedImage image = new BufferedImage(Math.max(1, content.getWidth()), Math.max(1, content.getHeight()),
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            content.paint(graphics);
            graphics.dispose();
            ImageIO.write(image, "png", imageFile.toFile());
            System.out.println("UNIMUTE_LAUNCH_CHOICE dump=" + textFile + " image=" + imageFile
                    + " window=" + frame.getWidth() + "x" + frame.getHeight());
        } catch (IOException unwritable) {
            reportDefect("选择窗证据写不出来: " + directory, unwritable);
        }
    }

    /** 画不出来/证据写不下来时的唯一出口：一行带码的记录，不静默。 */
    private static void reportDefect(String reason, Throwable cause) {
        System.out.println("UNIMUTE_LAUNCH_CHOICE defect=" + reason + (cause == null ? "" : " · " + cause));
        System.out.flush();
    }
}
