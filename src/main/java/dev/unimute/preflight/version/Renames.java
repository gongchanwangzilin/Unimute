package dev.unimute.preflight.version;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 两张表之间的「类名候选关系」：一个名字在 A 里有、在 B 里没有，B 里多出来的某个名字是不是它。
 *
 * <p><b>这不是改名表，是候选表。</b>改名表要有人签字，候选表只陈述「哪两条证据指向同一个结论」。
 * 方向是固定的：{@code from} → {@code to}，因为改名、挪包、拆分这三种事都是有方向的，
 * 反过来问会得到另一组答案（26.3 的 {@code Identifier} 在 1.21.1 里并不存在，这不是「改回去」）。
 *
 * <p>两档证据，强度不同，**都必须一对一**：
 *
 * <ol>
 *   <li>{@link Evidence#MOVED_SIMPLE_NAME}：简单名相同、包不同，且 B 里只有一处候选
 *       （{@code FogRenderer} → {@code client/renderer/fog/FogRenderer}）。</li>
 *   <li>{@link Evidence#SAME_MEMBER_SURFACE}：成员描述符多重集完全相同、且成员数不少于
 *       {@value #MIN_SURFACE_MEMBERS}，B 里只有一处候选。两个类有一样的成员形状，可能只是巧合，
 *       所以它排在第二档，且门槛不低。</li>
 * </ol>
 *
 * <p>候选不唯一时给 {@link Evidence#AMBIGUOUS}：<b>不猜</b>。把「两个都可能」写成「就是它」，
 * 下一步就会有人拿这个结论去补类名，而补错了的后果在运行期才出现。
 *
 * <p>成员描述符只取**擦除后**的形态，与引用面一致（泛型签名不读，见 {@code ArtifactScan}）。
 */
public final class Renames {

    /** 一档证据：凭什么认为这两个名字是同一个东西。 */
    public enum Evidence {
        /** 简单名相同、包不同，目标侧唯一。 */
        MOVED_SIMPLE_NAME,
        /** 成员描述符多重集相同（≥ {@value Renames#MIN_SURFACE_MEMBERS} 个成员），目标侧唯一。 */
        SAME_MEMBER_SURFACE,
        /** 有 2 处以上候选：不判。 */
        AMBIGUOUS
    }

    /** 至少这么多个成员才开始比「形状」——两三个成员的类撞上太容易。 */
    public static final int MIN_SURFACE_MEMBERS = 4;

    /**
     * 一条候选关系。
     *
     * @param from     源表里的类名（制品字节码里就是这个）
     * @param to       目标表里的候选类名
     * @param evidence 依据档位
     * @param detail   证据原文：候选数、成员数、包位置
     */
    public record Candidate(String from, String to, Evidence evidence, String detail) {}

    private Renames() {}

    /**
     * 从 {@code from} 到 {@code to} 的类名候选关系，按源类名排序（确定性：同输入同输出）。
     *
     * <p>只处理「源表有、目标表没有」的类；两表都有的名字不是改名问题。
     */
    public static List<Candidate> between(SymbolTable from, SymbolTable to) {
        Set<String> fromNames = from.classNames();
        Set<String> toNames = to.classNames();

        Map<String, List<String>> addedBySimpleName = new HashMap<>();
        Map<String, List<String>> addedBySurface = new HashMap<>();
        for (String internalName : toNames) {
            if (fromNames.contains(internalName) || !memberCovered(to, internalName)) {
                continue;
            }
            addedBySimpleName.computeIfAbsent(simpleName(internalName), key -> new ArrayList<>()).add(internalName);
            addedBySurface.computeIfAbsent(surfaceKey(to.memberFactsOf(internalName)), key -> new ArrayList<>())
                    .add(internalName);
        }

        List<Candidate> candidates = new ArrayList<>();
        for (String gone : new TreeSet<>(fromNames)) {
            if (toNames.contains(gone) || !memberCovered(from, gone)) {
                continue;
            }
            List<String> sameSimple = new ArrayList<>(addedBySimpleName.getOrDefault(simpleName(gone), List.of()));
            if (!sameSimple.isEmpty()) {
                candidates.add(candidate(gone, sorted(sameSimple), Evidence.MOVED_SIMPLE_NAME,
                        "简单名相同、包不同：目标表里 " + sameSimple.size() + " 处同名"));
                continue;
            }
            List<SymbolTable.MemberFacts> surface = from.memberFactsOf(gone);
            if (surface.size() < MIN_SURFACE_MEMBERS) {
                continue;
            }
            List<String> sameSurface = new ArrayList<>(addedBySurface.getOrDefault(surfaceKey(surface), List.of()));
            if (sameSurface.isEmpty()) {
                continue;
            }
            candidates.add(candidate(gone, sorted(sameSurface), Evidence.SAME_MEMBER_SURFACE,
                    "成员形状相同（" + surface.size() + " 个成员描述符完全一致），目标表里 "
                            + sameSurface.size() + " 处"));
        }
        return List.copyOf(candidates);
    }

    /**
     * 只比较**成员表完整**的类：库类在这几张表里只收了名字，拿它们的简单名去配，
     * 会把 guava 的 {@code ImmutableEntry} 配到 icu 的同名类上——那不是改名，是两家不同的库。
     */
    private static boolean memberCovered(SymbolTable table, String internalName) {
        return table.coverageOf(internalName).map(SymbolTable.Prefix::members).orElse(false);
    }

    private static Candidate candidate(String gone, List<String> targets, Evidence evidence, String detail) {
        if (targets.size() > 1) {
            return new Candidate(gone, String.join(" | ", targets), Evidence.AMBIGUOUS, detail);
        }
        return new Candidate(gone, targets.get(0), evidence, detail);
    }

    private static List<String> sorted(List<String> names) {
        List<String> copy = new ArrayList<>(new TreeSet<>(names));
        return copy;
    }

    /** 成员描述符的多重集写成排序后的键：形状相同 ⇔ 这个键相同。 */
    private static String surfaceKey(List<SymbolTable.MemberFacts> members) {
        Map<String, Integer> counts = new TreeMap<>();
        for (SymbolTable.MemberFacts member : members) {
            counts.merge(member.kind() + " " + member.descriptor(), 1, Integer::sum);
        }
        StringBuilder key = new StringBuilder();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            key.append(entry.getValue()).append('x').append(entry.getKey()).append('\n');
        }
        return key.toString();
    }

    private static String simpleName(String internalName) {
        int slash = internalName.lastIndexOf('/');
        return slash < 0 ? internalName : internalName.substring(slash + 1);
    }

    /** 报表用的一行。 */
    public static String line(Candidate candidate) {
        return candidate.evidence() + "\t" + candidate.from() + "\t" + candidate.to() + "\t" + candidate.detail();
    }

    /** 按档位汇总，给报表用：确定性顺序。 */
    public static Map<Evidence, Integer> tally(List<Candidate> candidates) {
        Map<Evidence, Integer> counts = new LinkedHashMap<>();
        for (Evidence evidence : Evidence.values()) {
            counts.put(evidence, 0);
        }
        for (Candidate candidate : candidates) {
            counts.merge(candidate.evidence(), 1, Integer::sum);
        }
        return counts;
    }

    /** 只有这两档是可以拿去补类名的；{@link Evidence#AMBIGUOUS} 不算。 */
    public static boolean proven(Evidence evidence) {
        return evidence == Evidence.MOVED_SIMPLE_NAME || evidence == Evidence.SAME_MEMBER_SURFACE;
    }
}
