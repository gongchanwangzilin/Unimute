package dev.unimute.host;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 阶段顺序机：只做一件事——判断「能不能进下一个阶段」，并把已进入的阶段按顺序记下来供 trace 使用。
 *
 * <p>三种拒绝都带阶段名与原因（CLS-018）：
 * <ul>
 *   <li>第一个阶段不是 {@link Phase#FIRST}；</li>
 *   <li>跳阶段（后面的阶段不允许以当前阶段为前驱）；</li>
 *   <li>回退或 {@code SHUTDOWN} 之后再进入任何阶段。</li>
 * </ul>
 */
public final class PhaseMachine {

    private final List<Phase> entered = new ArrayList<>();
    private Phase current;

    /** 尚未进入任何阶段时返回 true。 */
    public boolean notStarted() {
        return current == null;
    }

    /** 当前阶段；尚未开始时抛错而不是返回 null（null 会让调用方静默做出错误判断）。 */
    public Phase current() {
        if (current == null) {
            throw new IllegalStateException("生命周期尚未进入任何阶段，当前阶段不存在");
        }
        return current;
    }

    /** 已进入阶段的顺序快照，含重复的 TICK。 */
    public List<Phase> entered() {
        return List.copyOf(entered);
    }

    /** 进入下一个阶段；非法转移抛 {@link Phase.IllegalTransition}。 */
    public void enter(Phase next) {
        if (current == null) {
            if (next != Phase.FIRST) {
                throw new Phase.IllegalTransition("尚未开始", next,
                        "生命周期必须从 " + Phase.FIRST + " 开始，而第一个进入的阶段是 " + next);
            }
            current = next;
            entered.add(next);
            return;
        }
        if (current.isTerminal()) {
            throw new Phase.IllegalTransition(current.name(), next,
                    "SHUTDOWN 是终止阶段，之后不得再进入任何阶段");
        }
        if (!next.allowedPredecessors().contains(current)) {
            throw new Phase.IllegalTransition(current.name(), next, describeRefusal(next));
        }
        current = next;
        entered.add(next);
    }

    private String describeRefusal(Phase next) {
        List<Phase> skipped = skippedBetween(next);
        String expectation = "只允许从 " + current + " 进入 " + current.allowedSuccessors().stream()
                .map(Phase::name)
                .collect(Collectors.joining(" 或 "));
        if (skipped.isEmpty()) {
            return expectation + "；" + next + " 不是 " + current + " 的合法后继（回退或嵌套都是不允许的）";
        }
        return expectation + "；跳过了必须经过的阶段 "
                + skipped.stream().map(Phase::name).collect(Collectors.joining("、"));
    }

    private List<Phase> skippedBetween(Phase next) {
        List<Phase> skipped = new ArrayList<>();
        if (next.ordinal() > current.ordinal() + 1) {
            for (Phase phase : Phase.values()) {
                if (phase.ordinal() > current.ordinal() && phase.ordinal() < next.ordinal()) {
                    skipped.add(phase);
                }
            }
        }
        return skipped;
    }
}
