package dev.unimute.boot.launchchoice;

import dev.unimute.host.arbitration.ArbitrationDecision;
import dev.unimute.host.arbitration.ArbitrationFinding;
import dev.unimute.host.arbitration.ArbitrationSummary;
import dev.unimute.host.arbitration.Arbitrator;
import dev.unimute.host.arbitration.DependencyClosure;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 启动前的选择界面<b>模型</b>：两组并排、各自一棵闭包树，玩家按选项做决定。
 *
 * <h2>为什么这里没有一行 GL 调用</h2>
 *
 * <p>绘制归 L6 的窗口那一层（`boot/ui/**`），本类只产出<b>可渲染的行</b>与<b>决定</b>。
 * 这样界面逻辑能在没有 OpenGL 的情况下被测试打到（停跑令期间唯一的验证手段），
 * 而接线只有一处：L6 把 {@link #render(int)} 的行交给它自己的文字渲染器。
 *
 * <h2>规则（用户 2026-11-30）</h2>
 *
 * <ul>
 *   <li>默认展开<b>两层</b>（L1/L2），更深的套娃折叠起来，玩家可以自己展开；</li>
 *   <li>三选一：选 A / 选 B / <b>两个都不启用</b>；</li>
 *   <li>GLOBAL_IMPACT 只有两个：留它 / 留玩法，<b>没有「都留，先跑跑看」</b>；</li>
 *   <li>文案只许 ASCII（早期字体资源未就绪时 CJK 一定是方框），由
 *       {@link ArbitrationSummary#requireAscii} 当场拦。</li>
 * </ul>
 */
public final class LaunchChoiceScreen {

    /** 默认展开的层数。两层覆盖「谁依赖它 + 谁依赖那些模组」，更深的要玩家主动展开。 */
    public static final int DEFAULT_EXPANDED_DEPTH = 2;

    /** 界面上一个可选项。 */
    public record Option(String id, String label, List<String> disabledArtifacts) {
        public Option {
            disabledArtifacts = List.copyOf(disabledArtifacts);
        }
    }

    private final ArbitrationFinding finding;
    private final List<Option> options = new ArrayList<>();
    private int selectedOption;
    private int expandedDepth = DEFAULT_EXPANDED_DEPTH;

    /**
     * 构造一次选择。
     *
     * @throws IllegalArgumentException 这条结论没有可选动作（{@link ArbitrationFinding.Options#BLOCKED}
     *                                  或 {@code WARN_ONLY}）——那种情形不该进选择界面，由汇总页说明
     */
    public LaunchChoiceScreen(ArbitrationFinding finding) {
        this.finding = finding;
        switch (finding.options()) {
            case CHOOSE_ONE -> {
                for (ArbitrationFinding.Side side : finding.sides()) {
                    options.add(new Option(side.id(), "Keep " + side.label(), finding.disabledIfKeeping(side.id())));
                }
                options.add(new Option("none", "Disable all of them", finding.disabledIfKeepingNone()));
            }
            case KEEP_IT_OR_GAMEPLAY -> {
                options.add(new Option("it", "Keep " + finding.sides().get(0).label(), finding.disabledIfKeeping("it")));
                options.add(new Option(
                        "gameplay", "Keep your gameplay (move it out)", finding.disabledIfKeeping("gameplay")));
            }
            case WARN_ONLY, BLOCKED -> throw new IllegalArgumentException(
                    "结论 " + finding.kind() + " " + finding.subject() + " 没有可选动作（" + finding.options()
                            + "），不该进选择界面");
        }
    }

    /** 这条结论要不要单独占一屏选择。{@code BLOCKED} 与提示档不占。 */
    public static boolean needsChoice(ArbitrationFinding finding) {
        return finding.options() == ArbitrationFinding.Options.CHOOSE_ONE
                || finding.options() == ArbitrationFinding.Options.KEEP_IT_OR_GAMEPLAY;
    }

    /** 汇总页：先让玩家看见全部问题，再进选择。 */
    public static List<String> summaryLines(Arbitrator.Result result) {
        List<String> lines = new ArrayList<>();
        lines.add("Unimute - conflict check before launch");
        lines.add("");
        lines.addAll(ArbitrationSummary.playerLines(result, ArbitrationSummary.Text.EN));
        lines.add("");
        lines.add("Nothing is loaded until you decide.");
        ArbitrationSummary.requireAscii(lines);
        return List.copyOf(lines);
    }

    public ArbitrationFinding finding() {
        return finding;
    }

    public List<Option> options() {
        return List.copyOf(options);
    }

    /** 当前高亮的选项下标；键盘上下移动，回车确认。 */
    public int selectedOption() {
        return selectedOption;
    }

    /** 选项数 ≥ 2（三选一时是 3），给界面摆位用。 */
    public void selectOption(int index) {
        if (index < 0 || index >= options.size()) {
            throw new IllegalArgumentException(
                    "选项下标越界：" + index + " 不在 0.." + (options.size() - 1) + "（" + finding.subject() + "）");
        }
        selectedOption = index;
    }

    public void moveSelection(int delta) {
        int size = options.size();
        selectedOption = Math.floorMod(selectedOption + delta, size);
    }

    public int expandedDepth() {
        return expandedDepth;
    }

    /** 展开更深一层；超过闭包实际深度就停在最深一层（不报错，玩家按多了而已）。 */
    public void expand() {
        expandedDepth++;
    }

    /** 收起到至少一层；最深一层是 1（根自己）。 */
    public void collapse() {
        expandedDepth = Math.max(1, expandedDepth - 1);
    }

    /** 回车：把当前高亮的选项变成决定。 */
    public ArbitrationDecision confirm() {
        Option option = options.get(selectedOption);
        return new ArbitrationDecision(
                finding.fingerprint(),
                finding.kind(),
                finding.subject(),
                option.id(),
                option.label(),
                option.disabledArtifacts());
    }

    /**
     * 渲染成 ASCII 行：标题、左右两栏（各一棵闭包树）、底部选项。
     *
     * @param width 目标宽度（字符数）；两栏平分，窄于 60 时退化成单栏上下排
     */
    public List<String> render(int width) {
        List<String> lines = new ArrayList<>();
        lines.add("=".repeat(Math.max(20, width)));
        lines.add(" " + finding.severity().name() + "  " + finding.kind().name().replace('_', ' ')
                + "  " + finding.subject());
        lines.add(" " + finding.what());
        lines.add(" " + finding.why());
        lines.add("");
        if (width < 60) {
            for (ArbitrationFinding.Side side : finding.sides()) {
                lines.add("[" + side.id().toUpperCase(java.util.Locale.ROOT) + "] " + side.label()
                        + "  (" + files(side.artifacts().size()) + ")");
                if (side.closure().affected() > 0) {
                    lines.add("    " + side.closure().affected() + " mod(s) depend on it");
                }
                appendTree(lines, side, "  ");
                lines.add("");
            }
        } else {
            int column = (width - 3) / 2;
            List<List<String>> panes = new ArrayList<>();
            for (ArbitrationFinding.Side side : finding.sides()) {
                List<String> pane = new ArrayList<>();
                pane.add("[" + side.id().toUpperCase(java.util.Locale.ROOT) + "] " + side.label()
                        + "  (" + files(side.artifacts().size()) + ")");
                if (side.closure().affected() > 0) {
                    pane.add("    " + side.closure().affected() + " mod(s) depend on it");
                }
                appendTree(pane, side, "  ");
                panes.add(pane);
            }
            int rows = panes.stream().mapToInt(List::size).max().orElse(0);
            for (int row = 0; row < rows; row++) {
                StringBuilder line = new StringBuilder();
                for (int pane = 0; pane < 2; pane++) {
                    String text = pane < panes.size() && row < panes.get(pane).size()
                            ? panes.get(pane).get(row)
                            : "";
                    line.append(pad(text, column)).append(pane == 0 ? " | " : "");
                }
                lines.add(line.toString());
            }
            lines.add("");
        }
        for (int index = 0; index < options.size(); index++) {
            Option option = options.get(index);
            lines.add((index == selectedOption ? " > " : "   ") + option.label()
                    + "   (moves " + files(option.disabledArtifacts().size()) + ")");
            if (index == selectedOption) {
                for (String name : listed(option.disabledArtifacts())) {
                    lines.add("       - " + name);
                }
            }
        }
        lines.add("");
        lines.add(" Up/Down select   PgUp/PgDn depth=" + expandedDepth + "   Enter confirm   Esc quit");
        lines.add(" Moved files go to mods/" + dev.unimute.host.arbitration.DisabledMods.DISABLED_DIR
                + "/<yyyyMMdd-HHmmss>/, listed in manifest.json - restore by moving them back");
        lines.add("=".repeat(Math.max(20, width)));
        ArbitrationSummary.requireAscii(lines);
        return List.copyOf(lines);
    }

    private void appendTree(List<String> lines, ArbitrationFinding.Side side, String indent) {
        for (DependencyClosure.Node root : side.closure().trees()) {
            appendNode(lines, root, 1, indent);
        }
    }

    private void appendNode(List<String> lines, DependencyClosure.Node node, int level, String indent) {
        String marker = node.children().isEmpty() ? "  " : (level < expandedDepth ? "v " : "> ");
        lines.add(indent + "L" + node.level() + " " + marker + node.modId());
        if (level >= expandedDepth) {
            if (!node.children().isEmpty()) {
                lines.add(indent + "  ... folded (" + node.children().size() + " more, press PgDn)");
            }
            return;
        }
        for (DependencyClosure.Node child : node.children()) {
            appendNode(lines, child, level + 1, indent + "  ");
        }
    }

    /** 「几个文件」永远是文件，不是模组：玩家移的是文件，模组数在闭包里另算。 */
    private static String files(int count) {
        return count == 1 ? "1 file" : count + " files";
    }

    /** 列名字：超过 5 个只列前 5 个并说清还有多少——不列名字玩家不知道移的是哪几个。 */
    private static List<String> listed(List<String> artifacts) {
        List<String> rows = new ArrayList<>(artifacts.subList(0, Math.min(5, artifacts.size())));
        if (artifacts.size() > 5) {
            rows.add("... and " + (artifacts.size() - 5) + " more");
        }
        return List.copyOf(rows);
    }

    private static String pad(String text, int width) {
        if (text.length() >= width) {
            return text.substring(0, Math.max(0, width - 1)) + "~";
        }
        return text + " ".repeat(width - text.length());
    }
}
