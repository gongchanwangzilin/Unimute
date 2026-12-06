package dev.unimute.host;

import dev.unimute.host.ShimSurfaceBaseline.Member;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.objectweb.asm.Opcodes;

/**
 * 上游成员集与我们的成员集逐条比对，产出**四栏**：
 *
 * <ul>
 *   <li>{@link Kind#MISSING}：上游有、我们没有（且是 {@code public}/{@code protected}）——模组链接它时
 *       {@code NoSuchMethodError}/{@code NoSuchFieldError}；</li>
 *   <li>{@link Kind#EXTRA}：我们有、上游没有（同样只看可见的）——它会让模组按一条上游不存在的形状走分支；</li>
 *   <li>{@link Kind#ABSENT_CLASS}：上游有整个类型、我们没有——{@code NoClassDefFoundError}；</li>
 *   <li>{@link Kind#OWN_CLASS}：我们有、上游基线里没有这个类——多半是我们自己的实现助手，但**也可能是
 *       基线缺了对应的 jar**，所以要逐条出现在表里而不是被过滤掉。</li>
 * </ul>
 *
 * <p><b>为什么只看 {@code public}/{@code protected}</b>：模组字节码能链接到的只有这两档。上游的
 * {@code private} 助手成员我们本来就不该照抄（我们是重写实现，不是搬运字节码），把它算进缺失会让闸门
 * 永远红在一个补不掉的栏上；而我们的 {@code private} 助手也不可能骗过模组。私有成员不参与比对这一条
 * 写在基准清单里（{@code members.visibility=public,protected}），不是这里的隐式约定。
 *
 * <p>合成成员两边都不看：{@code ACC_SYNTHETIC}/{@code ACC_BRIDGE} 是编译器产出的，形制由 javac 版本决定，
 * 不承载 API 语义。
 */
final class ShimSurfaceDiff {

    private ShimSurfaceDiff() {
    }

    enum Kind {
        MISSING,
        EXTRA,
        ABSENT_CLASS,
        OWN_CLASS
    }

    /** 一条差异：哪个类、哪个成员（类级差异时成员为空）、上游那一侧的 access（没有则为 0）。 */
    record Row(Kind kind, String owner, Member member, int upstreamAccess) {

        String key() {
            return kind == Kind.MISSING || kind == Kind.EXTRA
                    ? kind + "\t" + owner + "\t" + member.kind() + "\t" + member.name() + "\t" + member.descriptor()
                    : kind + "\t" + owner;
        }

        String describe() {
            String subject = member == null ? owner : owner + "#" + member.name() + member.descriptor();
            return kind + " " + subject;
        }
    }

    static Set<Member> visible(Map<Member, Integer> members) {
        Set<Member> visible = new TreeSet<>();
        for (Map.Entry<Member, Integer> entry : members.entrySet()) {
            Member member = entry.getKey();
            int access = entry.getValue();
            // ACC_BRIDGE（0x40）只有方法才有意义；同一个位在字段上是 ACC_VOLATILE，拿它排除字段
            // 会把 public volatile 字段整批判成「不存在」——这条差一点让第一条样本就少算一个成员。
            int excluded = Opcodes.ACC_SYNTHETIC | (Member.METHOD.equals(member.kind()) ? Opcodes.ACC_BRIDGE : 0);
            if ((access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED)) != 0 && (access & excluded) == 0) {
                visible.add(member);
            }
        }
        return visible;
    }

    /**
     * 逐类逐成员比对。
     *
     * <p>两边的成员表都收窄到可见成员；类名按内部名精确配对（我们提供的垫片类名与上游一致，
     * 不是 MC 类，不经任何重命名）。
     */
    static List<Row> diff(Map<String, Map<Member, Integer>> upstream, Map<String, Map<Member, Integer>> ours) {
        List<Row> rows = new ArrayList<>();
        Map<String, Map<Member, Integer>> upstreamSorted = new TreeMap<>(upstream);
        for (Map.Entry<String, Map<Member, Integer>> entry : new TreeMap<>(ours).entrySet()) {
            String owner = entry.getKey();
            Map<Member, Integer> theirs = upstreamSorted.get(owner);
            if (theirs == null) {
                rows.add(new Row(Kind.OWN_CLASS, owner, null, 0));
                continue;
            }
            Set<Member> theirsVisible = visible(theirs);
            Set<Member> oursVisible = visible(entry.getValue());
            for (Member member : new TreeSet<>(theirsVisible)) {
                if (!oursVisible.contains(member)) {
                    rows.add(new Row(Kind.MISSING, owner, member, theirs.get(member)));
                }
            }
            for (Member member : new TreeSet<>(oursVisible)) {
                if (!theirsVisible.contains(member)) {
                    rows.add(new Row(Kind.EXTRA, owner, member, 0));
                }
            }
        }
        for (String owner : upstreamSorted.keySet()) {
            if (!ours.containsKey(owner)) {
                rows.add(new Row(Kind.ABSENT_CLASS, owner, null, 0));
            }
        }
        rows.sort(Comparator.comparing(Row::kind).thenComparing(Row::owner)
                .thenComparing(row -> row.member() == null ? 0 : 1)
                .thenComparing(row -> row.member() == null ? new Member("F", "", "") : row.member()));
        return List.copyOf(rows);
    }

    /** 按栏计数，报表第一行就贴它：条数与性质必须一起给。 */
    static Map<Kind, Integer> tally(List<Row> rows) {
        Map<Kind, Integer> tally = new TreeMap<>();
        for (Kind kind : Kind.values()) {
            tally.put(kind, 0);
        }
        for (Row row : rows) {
            tally.merge(row.kind(), 1, Integer::sum);
        }
        return tally;
    }
}
