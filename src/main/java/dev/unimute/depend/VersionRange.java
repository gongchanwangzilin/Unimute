package dev.unimute.depend;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 版本范围求值：两种来源语法都支持，解析不了就明确说「解析不了」，绝不当成满足。
 *
 * <ul>
 *   <li><b>Fabric semver</b>：<code>&gt;=1.2 &lt;2</code>、<code>~1.2</code>、<code>^1.2</code>、
 *       <code>1.2.x</code>、<code>1.2.*</code>、<code>1.2.3</code>、<code>*</code>；空格分隔的多个比较符取合取；</li>
 *   <li><b>Maven</b>：<code>[1.0,2.0)</code>、<code>(1.0,2.0]</code>、<code>[1.0]</code>、
 *       <code>[1.0,)</code>、<code>(,2.0]</code>，逗号分隔的多段区间取析取。</li>
 * </ul>
 *
 * <p>判据只看第一个字符：以 {@code [} 或 {@code (} 开头按 Maven 解析，其余按 semver 解析。
 * 两种语法在真实制品里从不混用（Fabric 写 {@code >=1.20 <1.21}，Forge/NeoForge 写 {@code [1.20,1.21)}）。
 *
 * <p>版本号只接受点分数字（1~4 段）；出现预发布后缀、通配以外的字母、空段，一律
 * {@link Parsed.Unparseable}——那是「我们不支持这种写法」，不是「版本不满足」。
 */
public sealed interface VersionRange {

    /** 该范围是否接受这个版本。 */
    boolean matches(String version);

    /** 解析结果：要么是可求值的范围，要么是带具体原因的不可解析。 */
    sealed interface Parsed {

        record Accepted(VersionRange range) implements Parsed {}

        record Unparseable(String reason) implements Parsed {}
    }

    /** 解析一段范围文本。{@code null} 或空白视为不可解析——没有范围就不能当满足。 */
    static Parsed parse(String text) {
        if (text == null || text.isBlank()) {
            return new Parsed.Unparseable("版本范围为空");
        }
        String trimmed = text.trim();
        List<String> clauses = disjuncts(trimmed);
        if (clauses.size() > 1) {
            List<VersionRange> parsed = new ArrayList<>();
            for (String clause : clauses) {
                if (parse(clause) instanceof Parsed.Accepted accepted) {
                    parsed.add(accepted.range());
                }
            }
            if (parsed.isEmpty()) {
                return new Parsed.Unparseable("析取的每个子句都无法解析: " + trimmed);
            }
            return new Parsed.Accepted(new Disjunction(parsed));
        }
        char first = trimmed.charAt(0);
        if (first == '[' || first == '(') {
            return MavenRange.parse(trimmed);
        }
        return SemverRange.parse(trimmed);
    }

    /**
     * 求值入口：范围不可解析时返回 {@code null}，调用方必须把 {@code null} 当拒绝而不是放行。
     *
     * <p>{@code ||} 分隔的子句按「任一子句成立」求值——这就是 fabric.mod.json 把
     * {@code depends.<id>} 写成子句数组时的语义。有任一子句成立即成立（其余子句解析不了也不影响结论）；
     * 全部解析成功且都不成立才判不成立；否则判「不可解析」。
     */
    static Boolean matchesOrNull(String range, String version) {
        Parsed parsed = parse(range);
        if (parsed instanceof Parsed.Unparseable) {
            return null;
        }
        return ((Parsed.Accepted) parsed).range().matches(version);
    }

    /**
     * 按顶层 {@code ||} 切子句；{@code [}、{@code (} 里的内容不切。
     *
     * <p>只在 {@link #parse} 已经确认文本非空之后调用：「没写范围」由 parse 的
     * {@code Unparseable} 表达，不由 {@code null} 承担——让 null 同时表示「没写」和「解析不了」
     * 正是这条判据要消除的含糊。
     */
    static List<String> disjuncts(String range) {
        List<String> clauses = new java.util.ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int index = 0; index < range.length(); index++) {
            char current = range.charAt(index);
            if (current == '[' || current == '(') {
                depth++;
            } else if (current == ']' || current == ')') {
                depth--;
            } else if (depth == 0
                    && current == '|'
                    && index + 1 < range.length()
                    && range.charAt(index + 1) == '|') {
                clauses.add(range.substring(start, index).trim());
                index++;
                start = index + 1;
            }
        }
        clauses.add(range.substring(start).trim());
        return List.copyOf(clauses);
    }

    /**
     * {@code ||} 析取：任一子句成立即成立。
     *
     * <p>fabric.mod.json 把 {@code depends.<id>} 写成子句数组时的语义就是这个；解析在
     * {@link #parse} 里完成，因此「有一句解析不了」只会缩小析取，不会把整条范围判成满足。
     */
    record Disjunction(List<VersionRange> clauses) implements VersionRange {

        public Disjunction {
            clauses = List.copyOf(clauses);
            if (clauses.isEmpty()) {
                throw new IllegalArgumentException("析取至少需要一个子句");
            }
        }

        @Override
        public boolean matches(String version) {
            for (VersionRange clause : clauses) {
                if (clause.matches(version)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** semver：空格分隔的比较符取合取。
     *
     * @param comparators 每一项是 {@code >=}/{@code >}/{@code <=}/{@code <}/{@code =} 加版本，
     *                    或裸版本（{@code 1.2.x} 这类通配按前缀，{@code 1.2.3} 按相等）
     */
    record SemverRange(List<Comparator> comparators) implements VersionRange {

        public SemverRange {
            comparators = List.copyOf(comparators);
            if (comparators.isEmpty()) {
                throw new IllegalArgumentException("semver 范围至少需要一个比较符");
            }
        }

        enum Operator { ANY, EQUAL, GREATER, GREATER_OR_EQUAL, LESS, LESS_OR_EQUAL, PREFIX }

        /** 一个比较符：运算符 + 版本段（{@link Operator#ANY} 不需要版本）。 */
        record Comparator(Operator operator, List<Integer> segments) {

            boolean accepts(List<Integer> version) {
                if (operator == Operator.ANY) {
                    return true;
                }
                if (operator == Operator.PREFIX) {
                    return VersionOrder.startsWith(version, segments);
                }
                int order = VersionOrder.compare(version, segments);
                return switch (operator) {
                    case EQUAL -> order == 0;
                    case GREATER -> order > 0;
                    case GREATER_OR_EQUAL -> order >= 0;
                    case LESS -> order < 0;
                    case LESS_OR_EQUAL -> order <= 0;
                    case PREFIX, ANY -> true;
                };
            }
        }

        @Override
        public boolean matches(String version) {
            List<Integer> parsed = VersionOrder.parse(version);
            if (parsed.isEmpty()) {
                return false;
            }
            for (Comparator comparator : comparators) {
                if (!comparator.accepts(parsed)) {
                    return false;
                }
            }
            return true;
        }

        static Parsed parse(String text) {
            List<Comparator> comparators = new ArrayList<>();
            for (String token : text.split("\\s+")) {
                Parsed one = parseToken(token);
                if (one instanceof Parsed.Unparseable bad) {
                    return bad;
                }
                comparators.addAll(((SemverRange) ((Parsed.Accepted) one).range()).comparators());
            }
            return new Parsed.Accepted(new SemverRange(comparators));
        }

        private static Parsed parseToken(String token) {
            if (token.equals("*") || token.equalsIgnoreCase("x")) {
                return new Parsed.Accepted(new SemverRange(List.of(new Comparator(Operator.ANY, List.of()))));
            }
            String rest = token;
            Operator operator = null;
            for (Operator candidate :
                    List.of(Operator.GREATER_OR_EQUAL, Operator.LESS_OR_EQUAL, Operator.GREATER, Operator.LESS, Operator.EQUAL)) {
                String symbol = symbolOf(candidate);
                if (rest.startsWith(symbol)) {
                    operator = candidate;
                    rest = rest.substring(symbol.length());
                    break;
                }
            }
            if (rest.startsWith("~")) {
                operator = Operator.GREATER_OR_EQUAL;
                rest = rest.substring(1);
                return tildeOrCaret(rest, "~");
            }
            if (rest.startsWith("^")) {
                return tildeOrCaret(rest.substring(1), "^");
            }
            String wildcard = rest;
            if (wildcard.endsWith(".x") || wildcard.endsWith(".*")) {
                List<Integer> prefix = VersionOrder.parse(wildcard.substring(0, wildcard.length() - 2));
                if (prefix.isEmpty()) {
                    return new Parsed.Unparseable("通配范围的前缀不是版本号: " + token);
                }
                return new Parsed.Accepted(
                        new SemverRange(List.of(new Comparator(Operator.PREFIX, prefix))));
            }
            List<Integer> segments = VersionOrder.parse(rest);
            if (segments.isEmpty()) {
                return new Parsed.Unparseable("版本号不是点分数字: " + token);
            }
            return new Parsed.Accepted(
                    new SemverRange(List.of(new Comparator(operator == null ? Operator.EQUAL : operator, segments))));
        }

        /** {@code ~1.2} 等价于 {@code >=1.2 <1.3}；{@code ^1.2} 等价于 {@code >=1.2 <2.0}。 */
        private static Parsed tildeOrCaret(String rest, String marker) {
            List<Integer> segments = VersionOrder.parse(rest);
            if (segments.isEmpty()) {
                return new Parsed.Unparseable(marker + " 后的版本号不是点分数字: " + marker + rest);
            }
            List<Integer> upper;
            if (marker.equals("~")) {
                upper = List.of(segments.get(0), segments.size() > 1 ? segments.get(1) + 1 : 1);
            } else {
                upper = List.of(segments.get(0) + 1);
            }
            return new Parsed.Accepted(new SemverRange(List.of(
                    new Comparator(Operator.GREATER_OR_EQUAL, segments), new Comparator(Operator.LESS, upper))));
        }

        private static String symbolOf(Operator operator) {
            return switch (operator) {
                case EQUAL -> "=";
                case GREATER -> ">";
                case GREATER_OR_EQUAL -> ">=";
                case LESS -> "<";
                case LESS_OR_EQUAL -> "<=";
                case PREFIX, ANY -> "";
            };
        }
    }

    /** Maven 区间集合：逗号分隔的多段取析取。 */
    record MavenRange(List<Interval> intervals) implements VersionRange {

        public MavenRange {
            intervals = List.copyOf(intervals);
            if (intervals.isEmpty()) {
                throw new IllegalArgumentException("Maven 范围至少需要一段区间");
            }
        }

        record Interval(List<Integer> lower, boolean lowerInclusive, List<Integer> upper, boolean upperInclusive) {

            /**
             * 开区间端点：{@code [1.20,)} / {@code (,1.21]} 这类写法里空的一侧是「无界」，
             * 不是「等于空版本」。把空侧当 0 比会把 {@code [1.20,)} 判成不成立——
             * 那是 1.20.1 的 Forge 制品最常见的写法（geckolib / Placebo / architectury 都用它）。
             */
            boolean contains(List<Integer> version) {
                if (!lower.isEmpty()) {
                    int lowerOrder = VersionOrder.compare(version, lower);
                    if (lowerOrder < 0 || (lowerOrder == 0 && !lowerInclusive)) {
                        return false;
                    }
                }
                if (!upper.isEmpty()) {
                    int upperOrder = VersionOrder.compare(version, upper);
                    return upperOrder < 0 || (upperOrder == 0 && upperInclusive);
                }
                return true;
            }
        }

        @Override
        public boolean matches(String version) {
            List<Integer> parsed = VersionOrder.parse(version);
            if (parsed.isEmpty()) {
                return false;
            }
            for (Interval interval : intervals) {
                if (interval.contains(parsed)) {
                    return true;
                }
            }
            return false;
        }

        static Parsed parse(String text) {
            if (!text.endsWith("]") && !text.endsWith(")")) {
                return new Parsed.Unparseable("Maven 范围必须以 ] 或 ) 收尾: " + text);
            }
            List<Interval> intervals = new ArrayList<>();
            for (String part : splitTopLevel(text)) {
                Parsed interval = parseInterval(part);
                if (interval instanceof Parsed.Unparseable bad) {
                    return bad;
                }
                intervals.add(((MavenRange) ((Parsed.Accepted) interval).range()).intervals().get(0));
            }
            return new Parsed.Accepted(new MavenRange(intervals));
        }

        /** 顶层逗号切分：区间内部不含括号，因此按逗号切即可，但首尾的括号不能丢。 */
        private static List<String> splitTopLevel(String text) {
            List<String> parts = new ArrayList<>();
            int start = 0;
            int depth = 0;
            for (int index = 0; index < text.length(); index++) {
                char current = text.charAt(index);
                if (current == '[' || current == '(') {
                    depth++;
                } else if (current == ']' || current == ')') {
                    depth--;
                } else if (current == ',' && depth == 0) {
                    parts.add(text.substring(start, index));
                    start = index + 1;
                }
            }
            parts.add(text.substring(start));
            return parts;
        }

        private static Parsed parseInterval(String part) {
            String trimmed = part.trim();
            if (trimmed.length() < 2) {
                return new Parsed.Unparseable("Maven 区间过短: " + part);
            }
            boolean lowerInclusive = trimmed.startsWith("[");
            boolean upperInclusive = trimmed.endsWith("]");
            if (!lowerInclusive && !trimmed.startsWith("(")) {
                return new Parsed.Unparseable("Maven 区间必须以 [ 或 ( 开头: " + part);
            }
            String body = trimmed.substring(1, trimmed.length() - 1);
            int comma = body.indexOf(',');
            if (comma < 0) {
                if (!lowerInclusive || !upperInclusive) {
                    return new Parsed.Unparseable("单值 Maven 区间必须写成 [1.0]: " + part);
                }
                List<Integer> exact = VersionOrder.parse(body.trim());
                if (exact.isEmpty()) {
                    return new Parsed.Unparseable("Maven 单值区间的版本号不是点分数字: " + part);
                }
                return new Parsed.Accepted(new MavenRange(List.of(new Interval(exact, true, exact, true))));
            }
            List<Integer> lower = VersionOrder.parse(body.substring(0, comma).trim());
            List<Integer> upper = VersionOrder.parse(body.substring(comma + 1).trim());
            if (lower.isEmpty() && !body.substring(0, comma).trim().isEmpty()) {
                return new Parsed.Unparseable("Maven 下界不是点分数字: " + part);
            }
            if (upper.isEmpty() && !body.substring(comma + 1).trim().isEmpty()) {
                return new Parsed.Unparseable("Maven 上界不是点分数字: " + part);
            }
            return new Parsed.Accepted(new MavenRange(
                    List.of(new Interval(lower, lowerInclusive, upper, upperInclusive))));
        }
    }

    /** 点分数字版本号的解析与比较；任何非数字段都算不可解析。 */
    final class VersionOrder {

        private VersionOrder() {}

        /** 解析成段；返回空列表表示「不是点分数字版本号」。 */
        static List<Integer> parse(String version) {
            Objects.requireNonNull(version, "version");
            List<Integer> segments = new ArrayList<>();
            if (version.isBlank()) {
                return segments;
            }
            for (String segment : version.trim().split("\\.", -1)) {
                if (segment.isEmpty() || !segment.chars().allMatch(Character::isDigit)) {
                    return List.of();
                }
                segments.add(Integer.parseInt(segment));
            }
            return segments.size() > 4 ? List.of() : segments;
        }

        static boolean startsWith(List<Integer> version, List<Integer> prefix) {
            if (version.size() < prefix.size()) {
                return false;
            }
            for (int index = 0; index < prefix.size(); index++) {
                if (!version.get(index).equals(prefix.get(index))) {
                    return false;
                }
            }
            return true;
        }

        /** 缺的段按 0 补齐后逐段比较：{@code 1.2} 与 {@code 1.2.0} 相等。 */
        static int compare(List<Integer> left, List<Integer> right) {
            int length = Math.max(left.size(), right.size());
            for (int index = 0; index < length; index++) {
                int leftPart = index < left.size() ? left.get(index) : 0;
                int rightPart = index < right.size() ? right.get(index) : 0;
                if (leftPart != rightPart) {
                    return Integer.compare(leftPart, rightPart);
                }
            }
            return 0;
        }
    }
}
