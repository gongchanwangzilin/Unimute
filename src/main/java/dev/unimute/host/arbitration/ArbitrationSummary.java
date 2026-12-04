package dev.unimute.host.arbitration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 启动前的那一次汇总：把所有检测到的问题列成一张清单，再进选择界面。
 *
 * <h2>「宁可多报一次」（用户 2026-11-30）</h2>
 *
 * <p>清单里每条都写三样：<b>是什么 / 为什么 / 建议怎么做</b>。
 * {@link CompatFamilies.Severity#WARNING} 那档也进清单——只提示不等于不说。
 *
 * <h2>两种读者，两种排版</h2>
 *
 * <ul>
 *   <li>{@link #reportLines}：给日志与报告的 {@code key=value} 行，一条结论一行，机器好读；</li>
 *   <li>{@link #playerLines}：给玩家看的编号清单，人话在前、代码在后。</li>
 * </ul>
 *
 * <p>早期界面只许 ASCII（CREW §11 用户实测：MC 字体资源就绪前渲染 CJK 一定是方框），
 * 所以 {@link #playerLines} 走 EN 文案并在末尾用 {@link #requireAscii} 断言，
 * 一旦有人把中文塞进早期屏幕，这里会当场抛而不是让玩家看到方框。
 */
public final class ArbitrationSummary {

    /** 早期界面的文案语言。中文只作为本地化存在，不是默认。 */
    public enum Text {
        EN,
        ZH_CN
    }

    private ArbitrationSummary() {}

    /**
     * 报告行：一条结论一行，含归属、两侧标识、受影响件数与指纹。
     *
     * <p>头两行固定：第一行是总计 {@code blocking=N warning=M findings=K}，按它就能看出这轮该不该问玩家；
     * 第二行是按 kind 的条数 {@code kinds=…}——只给总数时，读者分不出「两件制品撞在同一个领域」
     * 与「只挂着一条观测」，而这正是决定要不要弹选择界面的那个差别。
     */
    public static List<String> reportLines(Arbitrator.Result result) {
        List<String> lines = new ArrayList<>();
        lines.add("arbitration blocking=" + result.blockingFindings().size()
                + " warning=" + result.warnings().size()
                + " findings=" + result.findings().size());
        lines.add("arbitration kinds=" + kindCounts(result));
        for (ArbitrationFinding finding : result.findings()) {
            lines.add(finding.logLine());
            for (String evidence : finding.evidence()) {
                lines.add("  evidence " + evidence);
            }
            for (DependencyClosure.Node root : rootsOf(finding)) {
                appendTree(lines, root, "  closure ", finding.options() == ArbitrationFinding.Options.WARN_ONLY);
            }
        }
        for (String observation : result.observations()) {
            lines.add("observation " + observation);
        }
        return List.copyOf(lines);
    }

    /** 按 kind 的条数，顺序取 {@link Arbitrator#countByKind} 的枚举序——两次运行印出来的顺序必须一样。 */
    private static String kindCounts(Arbitrator.Result result) {
        Map<String, Integer> counts = Arbitrator.countByKind(result);
        if (counts.isEmpty()) {
            return "none";
        }
        List<String> parts = new ArrayList<>();
        counts.forEach((kind, count) -> parts.add(kind + ":" + count));
        return String.join(",", parts);
    }

    /**
     * 玩家清单：编号 + 三行（what / why / do）。
     *
     * @param result 仲裁结果
     * @param locale 文案语言；{@code EN} 下由 {@link #requireAscii} 保证纯 ASCII
     */
    public static List<String> playerLines(Arbitrator.Result result, Text locale) {
        List<String> lines = new ArrayList<>();
        int index = 1;
        for (ArbitrationFinding finding : result.findings()) {
            lines.add(index + ". " + header(finding, locale));
            lines.add("   what: " + finding.what());
            lines.add("   why:  " + finding.why());
            lines.add("   do:   " + finding.remedy());
            lines.add("   sides: " + String.join(" | ", sideLabels(finding)));
            index++;
        }
        if (lines.isEmpty()) {
            lines.add(clean(locale));
        }
        if (locale == Text.EN) {
            requireAscii(lines);
        }
        return List.copyOf(lines);
    }

    private static String header(ArbitrationFinding finding, Text locale) {
        String severity = finding.severity().name().toLowerCase(Locale.ROOT);
        if (locale == Text.ZH_CN) {
            return switch (finding.kind()) {
                case DOMAIN_CONFLICT -> "[" + severity + "] 领域 " + finding.subject() + " 上有两份实现";
                case FAMILY_EXCLUSIVE -> "[" + severity + "] 互斥家族 " + finding.subject();
                case FAMILY_WARNING -> "[" + severity + "] 会重复的家族 " + finding.subject();
                case GLOBAL_IMPACT -> "[" + severity + "] 全局影响 " + finding.subject();
                case BREAKS_DECLARED -> "[" + severity + "] 制品自己声明不兼容 " + finding.subject();
                case MOD_ID_DUPLICATE -> "[" + severity + "] 同一个模组 id 出现两次：" + finding.subject();
                case DEPENDENCY_PROBLEM -> "[" + severity + "] 依赖问题：" + finding.subject();
            };
        }
        return switch (finding.kind()) {
            case DOMAIN_CONFLICT -> "[" + severity + "] two implementations for " + finding.subject();
            case FAMILY_EXCLUSIVE -> "[" + severity + "] exclusive family " + finding.subject();
            case FAMILY_WARNING -> "[" + severity + "] overlapping family " + finding.subject();
            case GLOBAL_IMPACT -> "[" + severity + "] wide-impact rewrite " + finding.subject();
            case BREAKS_DECLARED -> "[" + severity + "] declared incompatible: " + finding.subject();
            case MOD_ID_DUPLICATE -> "[" + severity + "] same mod id from two jars: " + finding.subject();
            case DEPENDENCY_PROBLEM -> "[" + severity + "] dependency problem: " + finding.subject();
        };
    }

    private static List<String> sideLabels(ArbitrationFinding finding) {
        List<String> labels = new ArrayList<>();
        for (ArbitrationFinding.Side side : finding.sides()) {
            labels.add(side.id() + "=" + side.label() + " (" + side.artifacts().size() + " jar, "
                    + side.closure().affected() + " dependent)");
        }
        return List.copyOf(labels);
    }

    private static String clean(Text locale) {
        if (locale == Text.ZH_CN) {
            return "没有需要处理的问题：本次检测到的冲突为零。";
        }
        return "No conflicts detected this launch.";
    }

    private static List<DependencyClosure.Node> rootsOf(ArbitrationFinding finding) {
        List<DependencyClosure.Node> roots = new ArrayList<>();
        for (ArbitrationFinding.Side side : finding.sides()) {
            roots.addAll(side.closure().trees());
        }
        return List.copyOf(roots);
    }

    /** 打印一棵闭包树；{@code warnOnly} 时只展开一层（提示档不需要玩家读完整棵树）。 */
    private static void appendTree(List<String> lines, DependencyClosure.Node node, String prefix, boolean warnOnly) {
        lines.add(prefix + "L" + node.level() + " " + node.modId() + " (" + node.artifact() + ")");
        if (warnOnly && node.level() >= 1) {
            return;
        }
        for (DependencyClosure.Node child : node.children()) {
            appendTree(lines, child, prefix, warnOnly);
        }
    }

    /** 早期屏幕的硬闸：任何非 ASCII 字符都抛——方框比缺字更糟，它会让玩家以为字体坏了。 */
    public static void requireAscii(List<String> lines) {
        for (String line : lines) {
            for (int index = 0; index < line.length(); index++) {
                if (line.charAt(index) > 0x7E) {
                    throw new IllegalStateException(
                            "早期界面只许 ASCII，这行第 " + index + " 个字符是 U+"
                                    + Integer.toHexString(line.charAt(index)).toUpperCase(Locale.ROOT) + "：" + line);
                }
            }
        }
    }
}
