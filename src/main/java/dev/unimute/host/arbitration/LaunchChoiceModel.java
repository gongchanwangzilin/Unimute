package dev.unimute.host.arbitration;

import java.util.ArrayList;
import java.util.List;

/**
 * 一条冲突结论的「可选项模型」：宿主侧负责把它变成 {@code ask(title, lines, optionCount)} 三个参数，
 * 界面只负责摆位与按键，**不 import 本包**、也不自己编选项。
 *
 * <p>选项怎么来必须只有一份实现。界面那边（{@code boot/launchchoice/LaunchChoiceScreen}）此前算过一份，
 * 但 {@code boot} 不许依赖 {@code host/arbitration}，所以真正共用的那一份住在这里，
 * 界面拿到的只是「标题 / 正文 / 选项个数」。
 *
 * <p>三态与上游一致：{@code CHOOSE_ONE} 是「每侧留一个 + 全禁」；{@code KEEP_IT_OR_GAMEPLAY} 是
 * 「留它 / 留玩法」两侧；{@code WARN_ONLY} 与 {@code BLOCKED} 没有可选动作，构造即拒绝——
 * 那两档不该进选择界面（一个只提示、一个只能停）。
 */
public final class LaunchChoiceModel {

    /**
     * 界面上一个可选项。
     *
     * @param id                {@code a}/{@code b}/…/{@code it}/{@code gameplay}/{@code none}
     * @param label             玩家看到的一行
     * @param disabledArtifacts 选它之后要移出去的制品
     */
    public record Option(String id, String label, List<String> disabledArtifacts) {
        public Option {
            disabledArtifacts = List.copyOf(disabledArtifacts);
        }
    }

    private final ArbitrationFinding finding;

    private final List<Option> options = new ArrayList<>();

    private int selected = -1;

    /**
     * @throws IllegalArgumentException 这条结论没有可选动作（{@code BLOCKED} / {@code WARN_ONLY}）
     */
    public LaunchChoiceModel(ArbitrationFinding finding) {
        this.finding = finding;
        switch (finding.options()) {
            case CHOOSE_ONE -> {
                for (ArbitrationFinding.Side side : finding.sides()) {
                    options.add(new Option(side.id(), "Keep " + side.label(),
                            finding.disabledIfKeeping(side.id())));
                }
                options.add(new Option("none", "Disable all of them", finding.disabledIfKeepingNone()));
            }
            case KEEP_IT_OR_GAMEPLAY -> {
                options.add(new Option("it", "Keep " + finding.sides().get(0).label(),
                        finding.disabledIfKeeping("it")));
                options.add(new Option("gameplay", "Keep your gameplay (move it out)",
                        finding.disabledIfKeeping("gameplay")));
            }
            case WARN_ONLY, BLOCKED -> throw new IllegalArgumentException("结论 " + finding.kind() + " "
                    + finding.subject() + " 没有可选动作（" + finding.options() + "），不该进选择界面");
        }
    }

    public ArbitrationFinding finding() {
        return finding;
    }

    /** 窗口标题：与日志同一句话的骨架，不另写一种说法。 */
    public String title() {
        return "Unimute: " + finding.kind().name() + " - " + finding.subject();
    }

    /**
     * 窗口正文：冲突本身一行 + 选项逐条列出（下标记在行首，界面直接照着摆）。
     *
     * <p>只许 ASCII：早期界面没有 CJK 字库，中文会渲染成方框；{@link ArbitrationSummary#requireAscii} 守着。
     */
    public List<String> lines() {
        List<String> lines = new ArrayList<>();
        lines.add(finding.logLine());
        lines.add("what: " + finding.what());
        lines.add("why: " + finding.why());
        lines.add("remedy: " + finding.remedy());
        lines.add("");
        for (int index = 0; index < options.size(); index++) {
            lines.add("[" + index + "] " + options.get(index).label());
        }
        ArbitrationSummary.requireAscii(lines);
        return List.copyOf(lines);
    }

    public int optionCount() {
        return options.size();
    }

    public List<Option> options() {
        return List.copyOf(options);
    }

    /**
     * 选中一个选项。
     *
     * @throws IllegalArgumentException 下标越界（界面给回的下标不落在 0..optionCount-1 就是它自己的错）
     */
    public void selectOption(int index) {
        if (index < 0 || index >= options.size()) {
            throw new IllegalArgumentException("选项下标越界：" + index + " 不在 0.." + (options.size() - 1)
                    + "（" + finding.subject() + "）");
        }
        selected = index;
    }

    /**
     * 把当前选中项变成决定。
     *
     * @throws IllegalStateException 还没选过（调用方必须先 {@link #selectOption(int)}）
     */
    public ArbitrationDecision confirm() {
        if (selected < 0) {
            throw new IllegalStateException("还没有选过任何一项（" + finding.kind() + " " + finding.subject()
                    + "）：先 selectOption(i) 再 confirm()");
        }
        Option option = options.get(selected);
        return new ArbitrationDecision(
                finding.fingerprint(),
                finding.kind(),
                finding.subject(),
                option.id(),
                option.label(),
                option.disabledArtifacts());
    }
}
