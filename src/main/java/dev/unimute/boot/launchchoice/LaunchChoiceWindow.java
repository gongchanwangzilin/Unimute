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
 * 启动前的选择窗：把模型给的内容行摆到玩家面前，把按键换成一个<b>下标</b>。
 *
 * <h2>分工（主导者 2026-11-30 裁定）</h2>
 *
 * <table border="1">
 *   <caption>谁负责哪一半</caption>
 *   <tr><th>内容</th><th>归属</th></tr>
 *   <tr><td>{@code title()} / {@code lines()} / {@code optionCount()}</td><td>模型（{@code host/arbitration}）</td></tr>
 *   <tr><td>{@code "> "} 前缀、分隔线、提示行、窗口、键</td><td>本窗</td></tr>
 *   <tr><td>判定与决定怎么写进存档</td><td>L5 的调用点</td></tr>
 * </table>
 *
 * <p>所以这里<b>一个仲裁类型都不 import</b>，也<b>一个字都不剥</b>：内容行原样显示，排版由本窗加。
 * 模型如果把排版留在 {@code lines()} 里（{@code " > "} 前缀或一整行 {@code ===}），本窗当场回它——
 * 那种情形下再排一次就是两套排版叠在一起，玩家看到的是错行，而错行会被当成「另一个选项」。
 *
 * <h2>返回值的三种形态，一个默认值都没有</h2>
 *
 * <ul>
 *   <li>{@code 0..optionCount-1}：玩家按了回车，这是选中的下标；</li>
 *   <li>{@link #NO_DECISION}：玩家关窗或按 Esc —— <b>调用方必须按「没选」拒绝装载并停</b>，
 *       这里绝不替他挑一边，也不返回一个「看起来像选了」的 0；</li>
 *   <li>抛 {@link IllegalStateException}（带 {@link #UI_LAUNCH_CHOICE_UNAVAILABLE}）：
 *       没有图形环境、窗建不出来、等人时被中断 —— 同样是「问不了玩家」，同样拒绝装载。</li>
 * </ul>
 *
 * <h2>为什么是 AWT/Swing，不是游戏内界面</h2>
 *
 * <p>这一问出现在装载之前——GL 上下文与资源包都还没有，游戏内界面那时画不出来。AWT 由 JVM 自带，
 * 是这个时刻唯一保证画得出来的画布，与失败页（{@code BootFailureWindow}）同一条理由。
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

    /** 本窗自己的排版宽度（字符数）。模型只给内容行，宽度不许它操心。 */
    public static final int RENDER_WIDTH = 96;

    /** 按键脚本（自证用）：逗号分隔的 {@code up/down/enter/cancel}。 */
    public static final String SCRIPT_PROPERTY = "unimute.launchchoice.script";

    /** 窗口证据目录（自证用）：写出 {@code launchchoice-page.png} 与 {@code launchchoice-page.txt}。 */
    public static final String DUMP_PROPERTY = "unimute.launchchoice.dump";

    /** 选中行前缀（本窗的排版，不是模型的内容）。 */
    private static final String SELECTED_MARKER = " > ";

    /** 未选中行前缀：与选中行等宽，摆位不会跳。 */
    private static final String PLAIN_MARKER = "   ";

    /** 底部提示行：键是玩家看的，属于排版。 */
    private static final String HINT = " Up/Down select   Enter confirm   Esc = do not load";

    private static final Color SHELL = new Color(0x1E1E1E);
    private static final Color BRAND = new Color(0xE6E6E6);
    private static final Color PICKED = new Color(0x3A4A2E);
    private static final Color PICKED_TEXT = new Color(0xFFF7C0);

    private static final int PADDING = 18;
    private static final int SCRIPT_STEP_MILLIS = 60;
    private static final int SEPARATOR_MIN = 20;

    private LaunchChoiceWindow() {}

    /**
     * 摆出选择窗并<b>阻塞</b>到玩家给出结果或关窗。
     *
     * @param title       窗口标题（模型给的，这里不拼）
     * @param lines       内容行，{@code LaunchChoiceModel#lines()} 的原样输出，<b>最后 {@code optionCount} 行是选项</b>
     * @param optionCount 选项个数
     * @return 选中的下标，或 {@link #NO_DECISION}（玩家没选）
     * @throws IllegalStateException 没有图形环境 / 窗建不出来 / 被中断，带 {@link #UI_LAUNCH_CHOICE_UNAVAILABLE}
     * @throws IllegalArgumentException 内容行不够、选项个数 &lt; 1、或内容行里带着本该归本窗的排版
     */
    public static int ask(String title, List<String> lines, int optionCount) {
        List<String> rows = List.copyOf(lines);
        if (optionCount < 1) {
            throw new IllegalArgumentException("选项个数必须 ≥ 1，收到 " + optionCount + "（" + title + "）");
        }
        if (rows.size() < optionCount) {
            throw new IllegalArgumentException("内容行只有 " + rows.size() + " 行，却有 " + optionCount
                    + " 个选项（" + title + "）：最后 optionCount 行必须是选项行");
        }
        requireContentOnly(rows);
        SplashText.requireAscii("launch-choice 标题", title);
        for (int index = 0; index < rows.size(); index++) {
            SplashText.requireAscii("launch-choice 第 " + (index + 1) + " 行", rows.get(index));
        }
        List<String> content = List.copyOf(rows.subList(0, rows.size() - optionCount));
        List<String> options = List.copyOf(rows.subList(rows.size() - optionCount, rows.size()));
        if (GraphicsEnvironment.isHeadless()) {
            throw unavailable("没有图形环境（headless）", null);
        }

        AtomicInteger chosen = new AtomicInteger(NO_DECISION);
        CountDownLatch closed = new CountDownLatch(1);
        try {
            SwingUtilities.invokeAndWait(() -> present(title, content, options, chosen, closed));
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
     * 内容行里不许出现本该归本窗的排版：{@code " > "} 前缀、一整行分隔线。
     *
     * <p>这两种形态都会让「哪一行是选项、哪一行被选中」出现两个来源。撞上就抛，不去猜、不去剥——
     * 剥掉之后模型以为自己在排版、本窗以为自己在排版，玩家看到的是两套叠在一起的错行。
     */
    private static void requireContentOnly(List<String> rows) {
        for (int index = 0; index < rows.size(); index++) {
            String row = rows.get(index);
            boolean marked = row.startsWith(SELECTED_MARKER);
            boolean separator = row.length() >= SEPARATOR_MIN && row.chars().allMatch(sign -> sign == '=');
            if (marked || separator) {
                throw new IllegalArgumentException("内容行第 " + (index + 1) + " 行带着排版：「" + row
                        + "」。'>' 前缀与分隔线归 LaunchChoiceWindow，lines() 只许内容行——"
                        + "请把排版留在本窗，别在模型里排一次再让本窗排第二次。");
            }
        }
    }

    private static void present(String title, List<String> content, List<String> options,
                                AtomicInteger chosen, CountDownLatch closed) {
        Font font = new Font(Font.MONOSPACED, Font.PLAIN, 13);
        ChoiceFrame frame = new ChoiceFrame(title);
        frame.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
        frame.setAlwaysOnTop(true);
        frame.setResizable(false);

        List<String> display = compose(content, options, 0);
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(SHELL);
        panel.setBorder(BorderFactory.createEmptyBorder(PADDING, PADDING, PADDING, PADDING));
        List<JLabel> labels = new ArrayList<>();
        for (String row : display) {
            JLabel label = new JLabel(row);
            label.setFont(font);
            label.setForeground(BRAND);
            label.setOpaque(true);
            label.setBackground(SHELL);
            labels.add(label);
            panel.add(label);
        }

        JScrollPane scroll = new JScrollPane(panel);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(SHELL);
        frame.setContentPane(scroll);

        int optionStart = content.size() + 2;
        int[] selected = {0};
        paintSelection(labels, optionStart, options, selected[0]);
        Runnable snapshot = () -> dump(title, labels, optionStart, options, selected[0], frame, panel);

        bind(frame, "unimute-choice-up", KeyEvent.VK_UP, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                selected[0] = Math.floorMod(selected[0] - 1, options.size());
                paintSelection(labels, optionStart, options, selected[0]);
            }
        });
        bind(frame, "unimute-choice-down", KeyEvent.VK_DOWN, new AbstractAction() {
            @Override
            public void actionPerformed(java.awt.event.ActionEvent event) {
                selected[0] = Math.floorMod(selected[0] + 1, options.size());
                paintSelection(labels, optionStart, options, selected[0]);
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

    /**
     * 本窗的排版：上下分隔线、内容行原样、空行、选项行（带前缀）、空行、提示行。
     *
     * <p>选项行的文字来自模型，前缀是本窗加的——所以「哪一行被高亮」只有一个来源，就是这里的下标。
     */
    private static List<String> compose(List<String> content, List<String> options, int selected) {
        List<String> rows = new ArrayList<>();
        rows.add("=".repeat(RENDER_WIDTH));
        rows.addAll(content);
        rows.add("");
        for (int index = 0; index < options.size(); index++) {
            rows.add((index == selected ? SELECTED_MARKER : PLAIN_MARKER) + options.get(index));
        }
        rows.add("");
        rows.add(HINT);
        rows.add("=".repeat(RENDER_WIDTH));
        return List.copyOf(rows);
    }

    /** 把选中行的前缀换成 {@code " > "}、其余换回 {@code "   "}；选项文字一个字不动。 */
    private static void paintSelection(List<JLabel> labels, int optionStart, List<String> options, int selected) {
        for (int index = 0; index < options.size(); index++) {
            boolean picked = index == selected;
            labels.get(optionStart + index)
                    .setText((picked ? SELECTED_MARKER : PLAIN_MARKER) + options.get(index));
            labels.get(optionStart + index).setBackground(picked ? PICKED : SHELL);
            labels.get(optionStart + index).setForeground(picked ? PICKED_TEXT : BRAND);
        }
    }

    private static void bind(JFrame frame, String name, int keyCode, AbstractAction action) {
        JRootPane root = frame.getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(keyCode, 0), name);
        root.getActionMap().put(name, action);
    }

    /** 高过屏幕谁都读不全：按屏幕可用高度的八成封顶，多出来的靠滚动，不切字。 */
    private static void capHeight(JFrame frame) {
        int available = GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds().height;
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
     * <p>{@code compareAndSet} 同时承担「判重」与「定值」，所以「谁赢」不取决于按键到达的时机。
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
            default -> throw new IllegalArgumentException(
                    "按键脚本里不认识的动作：" + name + "（只认 up/down/enter/cancel）");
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
    private static void dump(String title, List<JLabel> labels, int optionStart, List<String> options,
                             int selected, JFrame frame, JPanel panel) {
        String configured = System.getProperty(DUMP_PROPERTY, "");
        if (configured.isBlank()) {
            return;
        }
        Path directory = Path.of(configured);
        try {
            Files.createDirectories(directory);
            StringBuilder mirror = new StringBuilder();
            mirror.append("title: ").append(title).append('\n');
            mirror.append("options: ").append(options.size()).append(" selected=").append(selected)
                    .append(" optionStart=").append(optionStart).append('\n');
            // 抄的是控件里**当前**的文字，不是最初那次排版的副本：自述必须等于屏幕。
            for (int index = 0; index < labels.size(); index++) {
                mirror.append("row ").append(index).append(": ").append(labels.get(index).getText()).append('\n');
            }
            Path textFile = directory.resolve("launchchoice-page.txt");
            Files.writeString(textFile, mirror.toString(), StandardCharsets.UTF_8);
            Path imageFile = directory.resolve("launchchoice-page.png");
            BufferedImage image = new BufferedImage(Math.max(1, panel.getWidth()), Math.max(1, panel.getHeight()),
                    BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = image.createGraphics();
            panel.paint(graphics);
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
