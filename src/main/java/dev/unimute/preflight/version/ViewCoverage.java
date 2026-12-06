package dev.unimute.preflight.version;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 视野证据：这次判定**看过多少**。与码是两条轴（见 {@link XVersionCodes} 的类注释）。
 *
 * <p>存在理由只有一条：{@code 不存在的结论} 需要凭据。凭据不是我方说「我查过了」，而是三档计数：
 *
 * <ol>
 *   <li>{@code checked}：真的在表里查过的引用；</li>
 *   <li>{@code unchecked}：类在表里、但这一类只收了名字（库类）→ 成员是否存在**未核**；</li>
 *   <li>{@code uncovered}：整个包前缀都不在表的覆盖范围里 → **我方没看过**。</li>
 * </ol>
 *
 * <p>只有 {@code CHECKED} 的引用可以进 {@code ABSENT} 那一路结论；后两档只能让结论带上「未证」。
 * 把三档折成一个数，就会出现「按码统计的拒绝数里混着我们的眼睛不够用」——那正是归因错的起点。
 */
public record ViewCoverage(int checked, int unchecked, int uncovered, List<String> reasons) {

    public enum Completeness { COMPLETE, INCOMPLETE }

    public ViewCoverage {
        if (checked < 0 || unchecked < 0 || uncovered < 0) {
            throw new IllegalArgumentException(
                    "计数不得为负: checked=" + checked + " unchecked=" + unchecked + " uncovered=" + uncovered);
        }
        Objects.requireNonNull(reasons, "reasons");
        reasons = List.copyOf(reasons);
    }

    public static ViewCoverage empty() {
        return new ViewCoverage(0, 0, 0, List.of());
    }

    public Completeness completeness() {
        return unchecked == 0 && uncovered == 0 ? Completeness.COMPLETE : Completeness.INCOMPLETE;
    }

    /** 一行：读报表的人要能看出「凭什么这个否定成立」。 */
    public String describe() {
        return "view=" + completeness() + " checked=" + checked + " unchecked=" + unchecked
                + " uncovered=" + uncovered
                + (reasons.isEmpty() ? "" : " reasons=" + String.join("；", reasons));
    }

    /** 累加器：判定过程中按引用逐条记，最后冻结成 {@link ViewCoverage}。 */
    public static final class Counter {
        private int checked;
        private int unchecked;
        private int uncovered;
        private final Set<String> reasons = new LinkedHashSet<>();

        public void checked() {
            checked++;
        }

        public void unchecked(String reason) {
            unchecked++;
            reasons.add(reason);
        }

        public void uncovered(String reason) {
            uncovered++;
            reasons.add(reason);
        }

        public ViewCoverage freeze() {
            List<String> ordered = new ArrayList<>(new TreeSet<>(reasons));
            return new ViewCoverage(checked, unchecked, uncovered, ordered);
        }
    }

    /** 给报表用的有序映射（键固定，缺=0 也写出来，读者不必区分「没有」与「0」）。 */
    public java.util.Map<String, Object> toJson() {
        java.util.Map<String, Object> map = new TreeMap<>();
        map.put("completeness", completeness().name());
        map.put("checked", checked);
        map.put("unchecked", unchecked);
        map.put("uncovered", uncovered);
        map.put("reasons", Collections.unmodifiableList(reasons));
        return map;
    }
}
