package dev.unimute.host.arbitration;

import dev.unimute.failure.AttributionTable;
import java.util.List;
import java.util.Locale;

/**
 * 启动前仲裁的一条结论。
 *
 * <h2>四段式告知是硬要求（用户 2026-11-30）</h2>
 *
 * <p>每条结论必须同时带：①归属（谁的账）②给玩家的一句话人话 ③给开发者能独立复核的证据
 * ④怎么修。缺任何一段，这条结论就是半成品——玩家看不懂，开发者查不出。
 *
 * <h2>三种动作，没有第四种</h2>
 *
 * <ul>
 *   <li>{@link Options#CHOOSE_ONE}：两侧二选一，或者都不启用；</li>
 *   <li>{@link Options#WARN_ONLY}：可共存，只报告；</li>
 *   <li>{@link Options#KEEP_IT_OR_GAMEPLAY}：留它 / 留玩法，<b>不给「都留，先跑跑看」</b>。</li>
 * </ul>
 *
 * <p>「先跑跑看」这个选项是用户明确否掉的：这类是总体性爆炸，容不得赌。玩家真想都留，
 * 只能自己去目录里改，改完下次启动会重新检测并再问一次。
 */
public record ArbitrationFinding(
        Kind kind,
        CompatFamilies.Severity severity,
        String subject,
        String what,
        String why,
        List<String> evidence,
        String remedy,
        AttributionTable.Debt attribution,
        List<Side> sides,
        Options options,
        String fingerprint) {

    /** 结论的种类。每一种对应一条判据，不许混用一个。 */
    public enum Kind {
        /** 同一领域两份权威实现，且我们桥接不了。 */
        DOMAIN_CONFLICT,
        /** 家族互斥（渲染后端 / 光影加载器 / 区块管线）。 */
        FAMILY_EXCLUSIVE,
        /** 家族可共存但会重复，只提示。 */
        FAMILY_WARNING,
        /** 全局影响：改写的目标波及的其它制品达到阈值。 */
        GLOBAL_IMPACT,
        /** 制品自己在描述符里写了 {@code breaks} / {@code CONFLICTS}：模组作者的原话，证据最强。 */
        BREAKS_DECLARED,
        /** 同一 modId 出现在两件制品上。 */
        MOD_ID_DUPLICATE,
        /** 依赖求值本身已经给出的问题（缺依赖 / 版本范围不符 / 声明级冲突），在这里变成启动前的可见项。 */
        DEPENDENCY_PROBLEM
    }

    /** 玩家能做什么。 */
    public enum Options {
        /** 选 A / 选 B / 两个都不启用。 */
        CHOOSE_ONE,
        /** 只报告。 */
        WARN_ONLY,
        /** 留它 / 留玩法（只有两个）。 */
        KEEP_IT_OR_GAMEPLAY,
        /**
         * 没有可选项，只能修现场（缺依赖、依赖环、版本范围不符）。
         *
         * <p>这一档必须存在：把它塞进 {@link #CHOOSE_ONE} 会让界面显示一个假的「二选一」，
         * 而玩家其实无从选起；写成 {@link #WARN_ONLY} 又会让它静默跑过去。
         */
        BLOCKED
    }

    /**
     * 一侧的可见事实。
     *
     * @param id       界面上的选项标识：{@code a} / {@code b} / {@code it} / {@code gameplay}
     * @param label    这一侧叫什么（家族实现名，或「被波及的 N 件」）
     * @param artifacts 这一侧的制品文件名（要移出的就是它们）
     * @param closure  依赖这一侧的模组反向闭包
     * @param modIds   这一侧涉及的模组 id
     */
    public record Side(
            String id, String label, List<String> modIds, List<String> artifacts, DependencyClosure.Closure closure) {
        public Side {
            artifacts = List.copyOf(artifacts);
            modIds = List.copyOf(modIds);
        }
    }

    public ArbitrationFinding {
        if (subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("finding.subject 不得为空");
        }
        if (what == null || what.isBlank() || why == null || why.isBlank()) {
            throw new IllegalArgumentException("finding 必须写清 what 与 why（" + kind + " " + subject + "）");
        }
        if (remedy == null || remedy.isBlank()) {
            throw new IllegalArgumentException("finding 必须给可修复指引（" + kind + " " + subject + "）");
        }
        evidence = List.copyOf(evidence);
        sides = List.copyOf(sides);
        if (options == Options.CHOOSE_ONE && sides.size() < 2) {
            throw new IllegalArgumentException("二选一至少要两侧：" + kind + " " + subject);
        }
        if (options == Options.KEEP_IT_OR_GAMEPLAY && sides.size() != 2) {
            throw new IllegalArgumentException("留它/留玩法只有两侧：" + kind + " " + subject);
        }
        if (severity == CompatFamilies.Severity.CRITICAL && options == Options.WARN_ONLY) {
            throw new IllegalArgumentException(
                "CRITICAL 却只 WARN_ONLY：" + kind + " " + subject + "——互斥必须让玩家选，不许只提示就放过去");
        }
    }

    /** 这条结论会不会拦住启动。 */
    public boolean blocking() {
        return severity == CompatFamilies.Severity.CRITICAL && options != Options.WARN_ONLY;
    }

    /**
     * 玩家「留这一侧」时要移出的制品：其它各侧的制品 + 各侧反向闭包里跟着停的制品。
     *
     * <p>语义写死的理由：界面上的第一个选项是「选 A」，意思是<b>留 A</b>；被移走的是 B。
     * 闭包里的依赖者必须一起移，否则它们会在加载期以「缺依赖」再崩一次——玩家会以为仲裁没生效。
     */
    public List<String> disabledIfKeeping(String sideId) {
        if (!sideIds().contains(sideId)) {
            throw new IllegalArgumentException(
                    "找不到侧 " + sideId + "（" + kind + " " + subject + "，可选 " + sideIds() + "）");
        }
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (Side side : sides) {
            if (!side.id().equals(sideId)) {
                out.addAll(side.artifacts());
                side.closure().trees().forEach(node -> collectArtifacts(node, out));
            }
        }
        return List.copyOf(out);
    }

    /** 玩家「两个都不启用」时要移出的制品：每一侧的全部制品 + 各自闭包。 */
    public List<String> disabledIfKeepingNone() {
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (Side side : sides) {
            out.addAll(side.artifacts());
            side.closure().trees().forEach(node -> collectArtifacts(node, out));
        }
        return List.copyOf(out);
    }

    private static void collectArtifacts(DependencyClosure.Node node, java.util.Set<String> sink) {
        if (!"?".equals(node.artifact())) {
            sink.add(node.artifact());
        }
        // 根自己的制品已在 side.artifacts 里；依赖者的制品必须一起停，否则它们会以「缺依赖」再崩一次。
        for (DependencyClosure.Node child : node.children()) {
            collectArtifacts(child, sink);
        }
    }

    public List<String> sideIds() {
        return sides.stream().map(Side::id).sorted().toList();
    }

    /** 日志里的一行：{@code conflict kind=… subject=… severity=… fingerprint=…}。 */
    public String logLine() {
        return "arbitration kind=" + kind.name().toLowerCase(Locale.ROOT)
                + " severity=" + severity.name().toLowerCase(Locale.ROOT)
                + " subject=" + subject
                + " attribution=" + attribution.name().toLowerCase(Locale.ROOT)
                + " sides=" + String.join(",", sideIds())
                + " affected_mods=" + affectedCount()
                + " fingerprint=" + fingerprint;
    }

    /** 受影响件数：所有侧闭包里除去本侧制品的模组数（界面与摘要共用这一份算法）。 */
    public int affectedCount() {
        java.util.Set<String> union = new java.util.TreeSet<>();
        for (Side side : sides) {
            union.addAll(side.closure().allModIds());
            union.removeAll(side.modIds());
        }
        return union.size();
    }
}
