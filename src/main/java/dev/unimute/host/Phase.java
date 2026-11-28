package dev.unimute.host;

import dev.unimute.failure.Attribution;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * 宿主生命周期阶段。顺序的唯一权威载体是 {@code docs/runtime-contract-v1.md}，
 * 这里是它的可执行形态（CLS-018）：允许的转移写成表，越界立刻抛 {@link IllegalTransition}。
 *
 * <pre>
 *   DISCOVER → CONVERT → PREFLIGHT → PLAN → REGISTER → INIT → TICK → SHUTDOWN
 *                                                         ↑  ↓
 *                                                         TICK（可重复）
 * </pre>
 *
 * <p>{@code SHUTDOWN} 是终止阶段：进入之后任何阶段都不再接受，包括它自己。
 */
public enum Phase {
    DISCOVER,
    CONVERT,
    PREFLIGHT,
    PLAN,
    REGISTER,
    INIT,
    TICK,
    SHUTDOWN;

    /** 唯一入口阶段：生命周期必须从这里开始。 */
    public static final Phase FIRST = DISCOVER;

    /** 或许从哪些阶段进入本阶段。空集合只对 {@link #FIRST} 成立。 */
    public Set<Phase> allowedPredecessors() {
        return switch (this) {
            case DISCOVER -> EnumSet.noneOf(Phase.class);
            case CONVERT, PREFLIGHT, PLAN, REGISTER, INIT -> EnumSet.of(previous());
            case TICK, SHUTDOWN -> EnumSet.of(INIT, TICK);
        };
    }

    /** 本阶段的唯一后继；{@link #TICK} 与 {@link #SHUTDOWN} 返回自身或 {@link #SHUTDOWN}。 */
    public List<Phase> allowedSuccessors() {
        return switch (this) {
            case DISCOVER, CONVERT, PREFLIGHT, PLAN, REGISTER, INIT -> List.of(values()[ordinal() + 1]);
            case TICK -> List.of(TICK, SHUTDOWN);
            case SHUTDOWN -> List.of();
        };
    }

    public boolean isTerminal() {
        return this == SHUTDOWN;
    }

    private Phase previous() {
        return values()[ordinal() - 1];
    }

    /**
     * 非法阶段转移。显式拒绝，带「从哪个阶段、想进哪个阶段、为什么不允许」三要素；
     * 归 {@code LOADER_DEFECT}：阶段顺序是加载器自己的不变量，与任何模组无关（CLS-022）。
     */
    public static final class IllegalTransition extends RuntimeException {

        public static final String CODE = "PHASE_TRANSITION_ILLEGAL";

        private final String from;
        private final Phase to;
        private final String reason;

        IllegalTransition(String from, Phase to, String reason) {
            super("非法阶段转移：" + from + " → " + to.name() + "；" + reason);
            this.from = from;
            this.to = to;
            this.reason = reason;
        }

        public String from() {
            return from;
        }

        public Phase to() {
            return to;
        }

        public String reason() {
            return reason;
        }

        /** 同一个拒绝的可记录形态：宿主不变量被破坏，且不需要任何模组参与即可复现。 */
        public LoadRefusal asRefusal() {
            return Refusals.refuse(new FailureClassifier.Draft(
                    CODE,
                    "runtime-kernel",
                    "CLS-018",
                    "阶段顺序是不变量：" + from + " 不允许进入 " + to.name() + "（" + reason + "）；"
                            + "生命周期必须是 DISCOVER→CONVERT→PREFLIGHT→PLAN→REGISTER→INIT→TICK→SHUTDOWN，"
                            + "TICK 可重复，SHUTDOWN 之后不再接受任何阶段",
                    new Attribution.LoaderInternal(
                            "runtime-kernel", "阶段转移必须与契约表一致，越界即拒绝而不是继续执行", true)));
        }
    }
}
