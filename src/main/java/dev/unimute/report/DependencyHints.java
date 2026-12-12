package dev.unimute.report;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.failure.Refusals;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 依赖提示：缺哪个前置、要求什么版本范围、我们实际提供的是什么版本。
 *
 * <h2>为什么必须点名三样</h2>
 *
 * <p>「缺前置」这句话单独说出来，玩家能做的最好的事就是猜。真正能行动的是三样一起给：
 * <b>缺哪个</b>（模组 id）、<b>要求什么</b>（它声明的范围原串）、<b>我们这边是什么</b>
 * （装着的版本，或「没有这件」）。少任何一样，玩家就要去翻日志，而日志里没有第三样。
 *
 * <h2>判据不算在这里</h2>
 *
 * <p>「满足 / 不满足 / 读不懂」由 {@code depend/DependencyGraph} 判，本类只负责说清楚。
 * 自己再判一次必然漂移：同一个范围在我们两处实现里给出两个结论，玩家会看到
 * 「提示说版本不对，日志却说满足」。所以 {@link Request} 里带的是<b>已经判好的</b>结论。
 *
 * <p>三种结局分别对应三个码：没装/版本不落在范围内是 {@code DEPENDENCY_MISSING}，
 * 范围语法我们读不了是 {@code DEPENDENCY_UNRESOLVABLE}（我方债），成环是 {@code DEPENDENCY_CYCLE}。
 * 「读不懂」不许写成「不满足」——那是把我们的未知记成制品的错。
 */
public final class DependencyHints {

    /** 依赖关系的三种事实形态。措辞按玩家要做什么分。 */
    public enum Kind {
        /** 本次加载里根本没有这件前置。 */
        MISSING("这个前置没有装"),
        /** 装了，但版本不落在它要求的范围里。 */
        RANGE_UNSATISFIED("装了，但版本不在它要求的范围里"),
        /** 范围写法合法但我们求值不了。归我方债。 */
        RANGE_UNPARSEABLE("加载器读不了这个版本范围"),
        /** 两件模组互相必需依赖，排不出顺序。 */
        CYCLE("这两件模组互相依赖成环");

        private final String sentence;

        Kind(String sentence) {
            this.sentence = sentence;
        }

        public String sentence() {
            return sentence;
        }
    }

    /**
     * 一条要渲染的依赖事实。
     *
     * @param fromMod       谁在要
     * @param missingMod    要的是谁
     * @param kind          已经判好的结论
     * @param requiredRange 声明的范围原串；没声明时传空串（会显示成「未声明（任意版本）」）
     * @param providedVersion 我们这边这件东西的版本；没有这件时传空串
     */
    public record Request(
            String fromMod, String missingMod, Kind kind, String requiredRange, String providedVersion) {
        public Request {
            requireText(fromMod, "request.fromMod");
            requireText(missingMod, "request.missingMod");
            Objects.requireNonNull(kind, "request.kind");
            if (requiredRange == null) {
                throw new IllegalArgumentException("范围原串不知道就传空串，不传 null: " + missingMod);
            }
            if (providedVersion == null) {
                throw new IllegalArgumentException("提供版本不知道就传空串，不传 null: " + missingMod);
            }
        }
    }

    /**
     * 一条提示。
     *
     * @param code 让这条提示成立的码（引用常量，不写裸串）
     */
    public record Hint(
            String fromMod, String missingMod, Kind kind, String requiredRange, String providedVersion, String code) {

        public Hint {
            requireText(fromMod, "hint.fromMod");
            requireText(missingMod, "hint.missingMod");
            Objects.requireNonNull(kind, "hint.kind");
            requireText(requiredRange, "hint.requiredRange");
            Objects.requireNonNull(providedVersion, "hint.providedVersion（不知道就传空串，不传 null）");
            requireText(code, "hint.code");
        }

        /** 我们这边是什么：一个版本，或一句「没有这件」。**不写空串冒充**。 */
        public String providedText() {
            return providedVersion.isBlank() ? "没有这件" : providedVersion;
        }

        /** 玩家该做什么。四种形态四种动作，不合并。 */
        public String next() {
            return switch (kind) {
                case MISSING -> "把 " + missingMod + " 装进 mods 目录（要求 " + requiredRange + "）；"
                        + "没有它这件模组这次不会加载。";
                case RANGE_UNSATISFIED -> "把 " + missingMod + " 换成 " + requiredRange + " 以内的版本"
                        + "（加载器这边看到的是 " + providedText() + "）。";
                case RANGE_UNPARSEABLE -> "把这一页交给加载器开发者：这个范围的写法加载器还没能求值，"
                        + "不是模组写错，也不是你装错了。";
                case CYCLE -> "去掉环上任意一条必需依赖再启动（环：" + fromMod + " ↔ " + missingMod + "）。";
            };
        }

        /** 报表里那一行：三样齐全，码在最后。 */
        public String line() {
            return "模组 " + fromMod + " 需要前置 " + missingMod + "（要求 " + requiredRange + "）："
                    + kind.sentence() + "（加载器这边提供的是 " + providedText() + "）。"
                    + "下一步：" + next() + "（码 " + code + "）";
        }
    }

    private DependencyHints() {}

    /** 把一条已经判好的依赖事实渲染成提示。 */
    public static Hint hint(Request request) {
        return new Hint(
                request.fromMod(),
                request.missingMod(),
                request.kind(),
                request.requiredRange().isBlank() ? "未声明（任意版本）" : request.requiredRange(),
                request.providedVersion(),
                codeOf(request.kind()));
    }

    /** 逐条渲染，顺序与输入一致（调用方负责给出确定性顺序）。 */
    public static List<Hint> hints(List<Request> requests) {
        Objects.requireNonNull(requests, "requests");
        List<Hint> hints = new ArrayList<>();
        for (Request request : requests) {
            hints.add(hint(request));
        }
        return List.copyOf(hints);
    }

    /** 整页文本：一条一段。 */
    public static String text(List<Hint> hints) {
        List<String> lines = new ArrayList<>();
        lines.add("Unimute 依赖提示 · 本次启动");
        lines.add("-".repeat(96));
        if (hints.isEmpty()) {
            lines.add("所有声明的前置都满足");
            return String.join("\n", lines) + "\n";
        }
        for (Hint hint : hints) {
            lines.add(hint.line());
        }
        return String.join("\n", lines) + "\n";
    }

    /**
     * 结论 → 码。三个码都来自已有的常量表：新增产出点不新增码，码表里已有的码才允许产。
     *
     * <p>「装了但版本不对」与「没装」共用一个码是上游语义：两者都是「必需依赖没有被满足」；
     * 分开的只是对玩家说的话。而「我们读不懂这个范围」必须是另一个码——那是我们的债。
     */
    static String codeOf(Kind kind) {
        return switch (kind) {
            case MISSING, RANGE_UNSATISFIED -> DependencyGraph.CODE_DEPENDENCY_MISSING;
            case RANGE_UNPARSEABLE -> Refusals.DEPENDENCY_UNRESOLVABLE;
            case CYCLE -> Refusals.DEPENDENCY_CYCLE;
        };
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("依赖提示字段不得为空: " + field);
        }
    }
}
