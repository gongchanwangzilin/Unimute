package dev.unimute.host.arbitration;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条冲突结论在界面上的<b>内容模型</b>：仲裁层出「给人看的内容」，引导层出「怎么显示」。
 *
 * <h2>边界（主导者 2026-11-30 裁定）</h2>
 *
 * <p>{@code boot/**} 整目录归 L6。所以这里<b>不画任何东西</b>：没有分隔线、没有 {@code "> "} 前缀、
 * 没有列宽补齐、没有坐标。{@link #lines()} 只出内容行（哪一侧、有几个文件、依赖链、
 * 每个选项会移走哪几个文件），前后加什么、怎么排两栏、光标怎么画，全部由 L6 的窗口决定。
 *
 * <p>这样切的好处不是"谁先占"，而是**显示形态可以变，判据不用动**：同一个模型既能给文字面板，
 * 也能给以后的图形界面。
 *
 * <h2>三种动作，没有第四种</h2>
 *
 * <ul>
 *   <li>{@link ArbitrationFinding.Options#CHOOSE_ONE}：每个成员一份 {@code Keep X}，外加「都不启用」；</li>
 *   <li>{@link ArbitrationFinding.Options#KEEP_IT_OR_GAMEPLAY}：只有「留它」与「留玩法」；</li>
 *   <li>提示档与 {@link ArbitrationFinding.Options#BLOCKED} <b>不进本模型</b>——它们没有可选项。</li>
 * </ul>
 */
public final class LaunchChoiceModel {

    /** 默认展开的层数。两层覆盖「谁依赖它 + 谁依赖那些模组」，更深的要玩家主动展开。 */
    public static final int DEFAULT_EXPANDED_DEPTH = 2;

    /** 界面上一个可选项：文案 + 会移动的文件。 */
    public record Option(String id, String label, List<String> disabledArtifacts) {
        public Option {
            disabledArtifacts = List.copyOf(disabledArtifacts);
        }
    }

    private final ArbitrationFinding finding;
    private final List<Option> options = new ArrayList<>();
    private int selectedOption = -1;
    private int expandedDepth = DEFAULT_EXPANDED_DEPTH;

    /**
     * 构造一次选择。
     *
     * @throws IllegalArgumentException 这条结论没有可选动作（{@link ArbitrationFinding.Options#BLOCKED}
     *                                  或 {@code WARN_ONLY}）——那种情形由汇总页说明，不该进选择
     */
    public LaunchChoiceModel(ArbitrationFinding finding) {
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

    /** 这条结论要不要占一屏选择。提示档与只报错的结论不占。 */
    public static boolean needsChoice(ArbitrationFinding finding) {
        return finding.options() == ArbitrationFinding.Options.CHOOSE_ONE
                || finding.options() == ArbitrationFinding.Options.KEEP_IT_OR_GAMEPLAY;
    }

    /** 汇总页内容：先让玩家看见全部问题，再进选择。只出内容行，排版归 L6。 */
    public static List<String> summaryLines(Arbitrator.Result result) {
        List<String> lines = new ArrayList<>();
        lines.add("Unimute - conflict check before launch");
        lines.addAll(ArbitrationSummary.playerLines(result, ArbitrationSummary.Text.EN));
        lines.add("Nothing is loaded until you decide.");
        ArbitrationSummary.requireAscii(lines);
        return List.copyOf(lines);
    }

    public ArbitrationFinding finding() {
        return finding;
    }

    /** 标题行：严重度 + 一句人话。窗口自己决定放哪、用什么字号。 */
    public String title() {
        return "Unimute: " + finding.severity().name() + " - " + finding.what();
    }

    /**
     * 全部内容行，按显示顺序：标题、为什么、两侧各一段、恢复入口提示、每个选项一段。
     *
     * <p>不含任何排版字符（分隔线、缩进、光标），也不做列宽补齐——那是显示层的事。
     *
     * <p><b>最后 {@link #optionCount()} 行必须是选项行</b>：{@code LaunchChoiceWindow} 按下标取的是
     * 尾部 {@code optionCount} 行，中间插进去的任何说明都会让「哪一行是选项」错位。
     */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        lines.add(title());
        lines.add("why: " + finding.why());
        for (ArbitrationFinding.Side side : finding.sides()) {
            lines.add("side " + side.id() + ": " + side.label() + " - " + files(side.artifacts().size())
                    + (side.closure().affected() == 0 ? "" : ", " + side.closure().affected() + " mod(s) depend on it"));
            lines.addAll(treeRows(side));
        }
        lines.add("Moved files go under mods/" + DisabledMods.DISABLED_DIR
                + "/<yyyyMMdd-HHmmss>/ and are listed in manifest.json there; restore from that manifest");
        for (Option option : options) {
            lines.add(optionLine(option));
        }
        ArbitrationSummary.requireAscii(lines);
        return List.copyOf(lines);
    }

    /** 某一侧的依赖闭包行（按当前展开深度）。 */
    public List<String> treeRows(ArbitrationFinding.Side side) {
        List<String> rows = new ArrayList<>();
        for (DependencyClosure.Node root : side.closure().trees()) {
            appendNode(rows, root, 0);
        }
        return List.copyOf(rows);
    }

    /** 一个选项的内容行：文案 + 会移动的文件名（超过 5 个说清还有多少）。 */
    public String optionLine(Option option) {
        StringBuilder line = new StringBuilder(option.label())
                .append(" - moves ").append(files(option.disabledArtifacts().size()));
        if (!option.disabledArtifacts().isEmpty()) {
            line.append(": ");
            int shown = Math.min(5, option.disabledArtifacts().size());
            line.append(String.join(", ", option.disabledArtifacts().subList(0, shown)));
            if (option.disabledArtifacts().size() > shown) {
                line.append(", ... and ").append(option.disabledArtifacts().size() - shown).append(" more");
            }
        }
        return line.toString();
    }

    public int optionCount() {
        return options.size();
    }

    /**
     * 选项表。<b>它不是给窗口画的</b>——窗口只拿 {@link #optionCount()} 回一个下标。
     * 这份表的用途是 L5 的两件事：把下标对回「玩家选了哪个目标」（写进 `conflict-choices.json`），
     * 以及在被要求显示「这一项会移走什么」时取那串文件名。
     */
    public List<Option> options() {
        return List.copyOf(options);
    }

    /**
     * 下标 → 决定，<b>不改当前高亮</b>。
     *
     * <p>这是给 L5 的接缝口：窗口只回 {@code int}，映射在这里完成。
     * 下标非法当场抛，不许把 {@code -1} 之类的「玩家没选」折成第一个选项——
     * 那会让一次「关闭窗口」变成一次「选了 A」的文件移动。
     */
    public ArbitrationDecision decisionAt(int index) {
        if (index < 0 || index >= options.size()) {
            throw new IllegalArgumentException(
                    "下标 " + index + " 不在 0.." + (options.size() - 1) + "（" + finding.subject()
                            + "）：「没选」不是一个可落盘的选择");
        }
        return decisionOf(options.get(index));
    }

    /** 全部候选决定（顺序与选项一致），窗口按下标用。 */
    public List<ArbitrationDecision> decisions() {
        List<ArbitrationDecision> decisions = new ArrayList<>();
        for (Option option : options) {
            decisions.add(decisionOf(option));
        }
        return List.copyOf(decisions);
    }

    public int selectedOption() {
        return selectedOption;
    }

    public void selectOption(int index) {
        if (index < 0 || index >= options.size()) {
            throw new IllegalArgumentException(
                    "选项下标越界：" + index + " 不在 0.." + (options.size() - 1) + "（" + finding.subject() + "）");
        }
        selectedOption = index;
    }

    public void moveSelection(int delta) {
        selectedOption = Math.floorMod(selectedOption + delta, options.size());
    }

    public int expandedDepth() {
        return expandedDepth;
    }

    /** 展开更深一层；超过闭包实际深度就停在最深一层（不报错，玩家按多了而已）。 */
    public void expand() {
        expandedDepth++;
    }

    /** 收起到至少一层。 */
    public void collapse() {
        expandedDepth = Math.max(1, expandedDepth - 1);
    }

    /**
     * 回车：把当前高亮的选项变成决定。
     *
     * @throws IllegalStateException 还没选过（调用方必须先 {@link #selectOption(int)}）——
     *                               默认高亮 0 会把一次「没选」变成「选了第一项」
     */
    public ArbitrationDecision confirm() {
        if (selectedOption < 0) {
            throw new IllegalStateException("还没有选过任何一项（" + finding.kind() + " " + finding.subject()
                    + "）：先 selectOption(i) 再 confirm()");
        }
        return decisionOf(options.get(selectedOption));
    }

    private ArbitrationDecision decisionOf(Option option) {
        return new ArbitrationDecision(
                finding.fingerprint(),
                finding.kind(),
                finding.subject(),
                option.id(),
                option.label(),
                option.disabledArtifacts());
    }

    /**
     * 树行：{@code depth} 从根算起，根是 0。到 {@link #expandedDepth()} 那一层若还有孩子，就折起来并说清有几个。
     *
     * <p>不返回超限的节点：返回会让「这一层也在面板上」，而玩家以为自己看到了全部依赖。
     */
    private void appendNode(List<String> rows, DependencyClosure.Node node, int depth) {
        boolean foldHere = depth + 1 >= expandedDepth && !node.children().isEmpty();
        rows.add("L" + node.level() + " " + node.modId()
                + (foldHere ? " (" + node.children().size() + " more, expand)" : ""));
        if (foldHere) {
            return;
        }
        for (DependencyClosure.Node child : node.children()) {
            appendNode(rows, child, depth + 1);
        }
    }

    /** 「几个文件」永远是文件，不是模组：玩家移的是文件，模组数在闭包里另算。 */
    private static String files(int count) {
        return count == 1 ? "1 file" : count + " files";
    }
}
