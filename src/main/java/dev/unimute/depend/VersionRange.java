package dev.unimute.depend;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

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
 * <p>范围端点的版本号只接受点分数字（1~4 段）外加一个可选的限定符，按 {@link #versionText} 归一：
 * {@code <1.20.2-}（Fabric 写的空预发布标记，等价于 {@code <1.20.2}）、{@code >=1.21-beta.2}
 * 这两种真实写法都必须能求值。端点里出现其它字母、或空段，一律 {@link Parsed.Unparseable}
 * ——那是「我们不支持这种写法」，不是「版本不满足」。
 *
 * <p>被比较的版本字符串允许带 Forge/NeoForge 限定符，按 {@link VersionText} 的规则归一：构建标记
 * （{@code +mc1.20.1}、{@code -forge}）丢弃不参与排序，预发布（{@code -beta}、{@code -rc1}）排在
 * 同核心的发行版之前，其余限定符判不了——判不了给 {@link Match#UNCERTAIN}，既不当满足也不当不满足。
 */
public sealed interface VersionRange {

    /** 三态裁定：确定成立、确定不成立、判不了。 */
    enum Match { MATCHES, DOES_NOT_MATCH, UNCERTAIN }

    /**
     * 纯数字限定符（{@code 3.0.0-0}、{@code 3.0.0-1}）的预发布名次。
     *
     * <p>Maven 里数值限定符排在所有具名限定符之后、发行版之前（{@code -alpha} < {@code -rc} < {@code -0} < 发行版），
     * 所以它取「紧贴发行版」的那一档。次序判据只依赖「任何预发布都早于同核心的发行版」与「数值之间按数值比」，
     * 与 {@code snapshot} 同档只在 {@code 3.0.0-1} 与 {@code 3.0.0-snapshot1} 这种我们不需要区分的比较上才可见。
     */
    int NUMERIC_PRERELEASE_RANK = -1;

    /**
     * 可比较的版本：核心数字段 + 预发布排名 + 预发布序号。
     *
     * <p>核心段按「缺段补 0」逐段比较（{@code 1.2} 与 {@code 1.2.0} 相等）；核心相同才比预发布。
     * 发行版排名为 0，预发布一律为负，因此 {@code 1.5.3-beta} 早于 {@code 1.5.3}（Maven 语义）。
     * 构建元数据在 {@link #versionText} 里就已丢弃，所以 {@code 1.5.3-forge+mc1.20.1} 与 {@code 1.5.3} 相等。
     */
    record Version(List<Integer> segments, int prereleaseRank, int prereleaseNumber) {

        public Version {
            segments = List.copyOf(segments);
        }

        /** 范围端点：范围文本里的版本号只接受点分数字，因此那里排名恒为 0。 */
        static Version release(List<Integer> segments) {
            return new Version(segments, 0, 0);
        }

        private int compareTo(Version other) {
            int length = Math.max(segments.size(), other.segments.size());
            for (int index = 0; index < length; index++) {
                int left = index < segments.size() ? segments.get(index) : 0;
                int right = index < other.segments.size() ? other.segments.get(index) : 0;
                if (left != right) {
                    return Integer.compare(left, right);
                }
            }
            if (prereleaseRank != other.prereleaseRank) {
                return Integer.compare(prereleaseRank, other.prereleaseRank);
            }
            return Integer.compare(prereleaseNumber, other.prereleaseNumber);
        }
    }

    /**
     * 版本字符串的归一结果：要么比较得了，要么说明哪个限定符让我们判不了。
     *
     * <p>{@link Unknown} 不是「不满足」：{@code 1.2.3-vegas} 这种限定符，我们既不知道它是否早于
     * 同核心的发行版，也不知道该不该忽略，只能说不确定——由调用方拒绝加载并写明原因。
     */
    sealed interface VersionText {

        record Known(Version version) implements VersionText {}

        /** @param qualifier 判不了的限定符原文，用于把「为什么判不了」写进拒绝理由 */
        record Unknown(String qualifier) implements VersionText {}
    }

    /** 该范围是否接受这个版本：只有确定成立才是 {@code true}。 */
    default boolean matches(String version) {
        return evaluate(version) == Match.MATCHES;
    }

    /** 范围文本与版本字符串的两参形式：只有确定成立才是 {@code true}，判不了（含范围解析不了）一律 {@code false}。 */
    static boolean matches(String range, String version) {
        return evaluate(range, version) == Match.MATCHES;
    }

    /** 版本确定可比较时的判定：各实现只在这里写一次区间与比较符逻辑。 */
    boolean decides(Version version);

    /**
     * 版本字符串的限定符判不了就给 {@link Match#UNCERTAIN}，判得了就按 {@link #decides} 裁定。
     *
     * <p>「判不了」不许折成 {@code false}：那会把一个真实制品当成版本不满足而拒绝，
     * 理由写成「不在范围内」，与事实相反。
     */
    default Match evaluate(String version) {
        VersionText text = versionText(version);
        if (text instanceof VersionText.Unknown) {
            return Match.UNCERTAIN;
        }
        return decides(((VersionText.Known) text).version()) ? Match.MATCHES : Match.DOES_NOT_MATCH;
    }

    /**
     * 三态求值入口：范围本身解析不了、或版本限定符不可判定，都给 {@link Match#UNCERTAIN}。
     *
     * <p>范围解析不了沿用 {@link Parsed.Unparseable} 这条既有判据（调用方必须当拒绝）。
     */
    static Match evaluate(String range, String version) {
        Parsed parsed = parse(range);
        if (parsed instanceof Parsed.Unparseable) {
            return Match.UNCERTAIN;
        }
        return ((Parsed.Accepted) parsed).range().evaluate(version);
    }

    /**
     * 把版本字符串归一成可比较的值。
     *
     * <p>规则（Forge/NeoForge 真实制品）：{@code +} 之后是构建元数据，整段丢弃；
     * {@code -} 之后的限定符若全部是构建标记（{@code forge}、{@code neoforge}、{@code mc1.20.1}
     * 这类）也丢弃；若以预发布关键字开头（{@code beta}、{@code rc1}）则记排名与序号；
     * <b>纯数字限定符（{@code 3.0.0-0}、{@code 3.0.0-1}）按 Maven 语义记成数值预发布</b>
     * （见 {@link #NUMERIC_PRERELEASE_RANK}）——{@code -0} 是「含所有预发布」的下界写法，
     * 判成读不懂会把写着它的正常制品拒掉（trinkets 的 {@code >=3.0.0-0}）；
     * 其余一律 {@link VersionText.Unknown}——我们说不出它排在哪里。
     */
    static VersionText versionText(String text) {
        if (text == null || text.isBlank()) {
            return new VersionText.Unknown("（版本号为空）");
        }
        String trimmed = text.trim();
        int plus = trimmed.indexOf('+');
        String withoutBuild = plus < 0 ? trimmed : trimmed.substring(0, plus);
        int dash = withoutBuild.indexOf('-');
        String core = dash < 0 ? withoutBuild : withoutBuild.substring(0, dash);
        String qualifier = dash < 0 ? "" : withoutBuild.substring(dash + 1);
        List<Integer> segments = VersionOrder.parse(core);
        if (segments.isEmpty()) {
            return new VersionText.Unknown(qualifier.isEmpty() ? trimmed : qualifier);
        }
        if (qualifier.isEmpty()) {
            return new VersionText.Known(Version.release(segments));
        }
        List<String> leftovers = new ArrayList<>();
        for (String token : qualifier.split("-")) {
            if (!isBuildMarker(token)) {
                leftovers.add(token);
            }
        }
        if (leftovers.isEmpty()) {
            return new VersionText.Known(Version.release(segments));
        }
        String head = leftovers.get(0).toLowerCase(Locale.ROOT);
        if (!head.isEmpty() && Character.isDigit(head.charAt(0))) {
            // 纯数字限定符（Maven 语义）：`3.0.0-0` 是「含所有预发布」的下界写法，fabric 生态里常见
            // （trinkets 的 `>=3.0.0-0`）。它就是「最小的预发布」：早于同核心的发行版，数值之间按数值比。
            // 判成 Unparseable 会把正常制品拒在能力缺口上——那是误杀，不是我们读不懂。
            // 后面还跟着点分记号时（`3.0.0-0.1`）只取首段数字当序号，与预发布关键字那条同一口径。
            return new VersionText.Known(new Version(
                    segments, NUMERIC_PRERELEASE_RANK, ordinal(leadingDigits(head))));
        }
        for (String keyword : prereleaseKeywords()) {
            if (!head.startsWith(keyword)) {
                continue;
            }
            String rest = head.substring(keyword.length());
            String ordinalDigits = rest.startsWith(".") ? rest.substring(1) : rest;
            if (digitsOnly(ordinalDigits)) {
                return new VersionText.Known(
                        new Version(segments, prereleaseRank(keyword), ordinal(ordinalDigits)));
            }
            // 关键字后面还跟着更多点分记号：`1.15-alpha.19.38.b`、`1.19-alpha.22.11.a`（fabric-api 的
            // 真实写法）。这些记号是预发布构建的流水号分段，次序判据只依赖「任何预发布都早于同核心的
            // 发行版」这一条，所以这里取首段数字当序号、其余分段丢弃——判成「读不懂」会让 fabric-api
            // 的六个内嵌模块整块跳过（NESTED_JAR_UNSUPPORTED），那是误杀不是能力缺口。
            String digits = leadingDigits(ordinalDigits);
            if (!digits.isEmpty()) {
                return new VersionText.Known(
                        new Version(segments, prereleaseRank(keyword), ordinal(digits)));
            }
        }
        return new VersionText.Unknown(qualifier);
    }

    /** 预发布关键字，按长度优先排序：{@code milestone} 先于 {@code m}，{@code preview} 先于 {@code pre}。 */
    private static List<String> prereleaseKeywords() {
        return List.of("snapshot", "preview", "milestone", "alpha", "beta", "pre", "rc", "ea", "m");
    }

    /**
     * 构建标记：不参与排序，出现即丢弃（不区分大小写）。
     *
     * <p>以 {@code mc} / {@code minecraft} 开头的一律算构建标记（{@code 1.5.3-forge+mc1.20.1}、
     * {@code 21.1.6-mc1.21}），它们是「给哪个游戏版本编的」，不是版本的高低。
     *
     * <p>{@code hotfix}（含 {@code hotfix1}/{@code hotfix2} 带编号的写法）归这里而不是预发布：它是
     * <b>同一发行版内的修补标记，不改变版本高低，只是构建标记</b>，所以 {@code 1.2.1-hotfix1} 与
     * {@code 1.2.1} 相等，满足 {@code [1.1.2,)}。预发布是指「还没发出来的候选版本」（{@code beta}/{@code rc}），
     * 两者语义相反，不能混进同一张表。
     */
    static boolean isBuildMarker(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        return switch (lower) {
            case "forge", "neoforge", "fabric", "quilt", "dev", "release" -> true;
            default -> lower.startsWith("mc")
                    || lower.startsWith("minecraft")
                    || isPlatformVersionTag(lower)
                    || (lower.startsWith("hotfix") && digitsOnly(lower.substring("hotfix".length())));
        };
    }

    /**
     * 点分数字形态的限定符：{@code 1.0.6-1.20.1}、{@code 2.0.0-1.20.1} 里那一段。
     *
     * <p>为什么它是构建标记而不是「判不了的限定符」：Forge/NeoForge 出版的制品普遍把<b>所编的游戏版本</b>
     * 直接缀在自身版本后面（{@code <模组版本>-<MC 版本>}），maven 坐标与描述符里到处都是。
     * 拒绝理由原本写「限定符既不是构建标记也不在预发布清单里」，但这一段就是「给哪个游戏编的」，
     * 与 {@code -mc1.20.1} 同义，只是省了前缀。**把它判成判不了，等于把最常见的写法判成不可判定**：
     * 真实制品 {@code journeymap} 的必需依赖 {@code [1.0.5,)} 会因此整件被拒。
     *
     * <p>只认「至少两段、全数字」：{@code -2}、{@code -beta1} 这类单段写法维持原判（前者 Maven 语义上
     * 高于发行版、后者是预发布），不在这里被吞掉。
     */
    private static boolean isPlatformVersionTag(String token) {
        if (token.indexOf('.') < 0) {
            return false;
        }
        for (int index = 0; index < token.length(); index++) {
            char character = token.charAt(index);
            if (character != '.' && (character < '0' || character > '9')) {
                return false;
            }
        }
        return true;
    }

    /**
     * 预发布关键字的名次：全部为负，数值越小越早。
     *
     * <p>预发布之间的相对次序只是内部约定（snapshot 最接近发行版），判据只依赖
     * 「任何预发布都早于同核心的发行版」这一条，因此只比较名次本身、不比较字母。
     */
    static int prereleaseRank(String keyword) {
        return switch (keyword) {
            case "snapshot" -> -1;
            case "rc" -> -2;
            case "preview", "pre", "ea" -> -3;
            case "milestone", "m" -> -4;
            case "beta" -> -5;
            case "alpha" -> -6;
            default -> 0;
        };
    }

    /** 前导数字串（{@code "19.38.b"} → {@code "19"}，没有前导数字给空串）。 */
    private static String leadingDigits(String text) {
        int digits = 0;
        while (digits < text.length() && Character.isDigit(text.charAt(digits))) {
            digits++;
        }
        return text.substring(0, digits);
    }

    private static boolean digitsOnly(String text) {
        for (int index = 0; index < text.length(); index++) {
            if (!Character.isDigit(text.charAt(index))) {
                return false;
            }
        }
        return true;
    }

    /** 限定符后面的序号（{@code rc1} 的 1）；超长序号按上限算，避免溢出。 */
    private static int ordinal(String digits) {
        if (digits.isEmpty()) {
            return 0;
        }
        return digits.length() > 9 ? Integer.MAX_VALUE : Integer.parseInt(digits);
    }

    /** 解析结果：要么是可求值的范围，要么是带具体原因的不可解析。 */
    sealed interface Parsed {

        record Accepted(VersionRange range) implements Parsed {}

        record Unparseable(String reason) implements Parsed {}
    }

    /**
     * 制品是不是**真写了**版本范围。{@code null} 与空白都是「没写」，与「写了但语法坏」是两件事：
     * 前者是模组没提要求，我们没有可违反的东西（按满足处理）；后者才是我们看不懂。
     *
     * <p>调用方必须先问这一句再 {@link #evaluate}——{@code evaluate} 只回答「这个范围能否求值」，
     * 它不区分「没写」和「写坏」，因为对一个真的空范围文本来说两者在语法上无从分辨。
     */
    static boolean declaresRange(String text) {
        return text != null && !text.isBlank();
    }

    /** 解析一段范围文本。空白文本在这里是不可解析的：调 {@link #evaluate} 之前先用 {@link #declaresRange} 判来源。 */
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
     * <p><b>保留原语义</b>：版本号只认点分数字，出现任何限定符一律 {@code false}。这条服务于
     * {@code depends.minecraft} 的目标版本闸门（{@link dev.unimute.convert.TargetVersion}），
     * 那次判定不许被三态求值改动。要按 Forge 限定符语义判定，用 {@link #evaluate(String, String)}。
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
        List<Integer> segments = VersionOrder.parse(version);
        if (segments.isEmpty()) {
            return false;
        }
        return ((Parsed.Accepted) parsed).range().decides(Version.release(segments));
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
        public boolean decides(Version version) {
            for (VersionRange clause : clauses) {
                if (clause.decides(version)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * 任一子句命中即 {@link Match#MATCHES}（一个确定的「是」不需要受别的子句不确定的影响）；
         * 都不命中、但有子句判不了，才只能说 {@link Match#UNCERTAIN}。
         */
        @Override
        public Match evaluate(String version) {
            boolean uncertain = false;
            for (VersionRange clause : clauses) {
                Match verdict = clause.evaluate(version);
                if (verdict == Match.MATCHES) {
                    return Match.MATCHES;
                }
                uncertain |= verdict == Match.UNCERTAIN;
            }
            return uncertain ? Match.UNCERTAIN : Match.DOES_NOT_MATCH;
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

        /**
         * 一个比较符：运算符 + 端点版本（{@link Operator#ANY} 不需要版本）。
         *
         * <p>端点带着预发布信息：{@code >=1.21-beta.2} 的下界是 {@code 1.21-beta.2} 本身，
         * 于是 {@code 1.21} 与 {@code 1.21.1} 都满足它。若把端点归一成纯发行版 {@code 1.21}，
         * 这个范围会把 1.21-beta.3 判成不满足——方向刚好反了。
         */
        record Comparator(Operator operator, Version bound) {

            boolean accepts(Version version) {
                if (operator == Operator.ANY) {
                    return true;
                }
                if (operator == Operator.PREFIX) {
                    return VersionOrder.startsWith(version.segments(), bound.segments());
                }
                int order = version.compareTo(bound);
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
        public boolean decides(Version version) {
            for (Comparator comparator : comparators) {
                if (!comparator.accepts(version)) {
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
                return new Parsed.Accepted(
                        new SemverRange(List.of(new Comparator(Operator.ANY, Version.release(List.of())))));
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
                return new Parsed.Accepted(new SemverRange(
                        List.of(new Comparator(Operator.PREFIX, Version.release(prefix)))));
            }
            return switch (endpointOf(rest)) {
                case VersionEndpoint.Value value -> new Parsed.Accepted(new SemverRange(List.of(
                        new Comparator(operator == null ? Operator.EQUAL : operator, value.version()))));
                case VersionEndpoint.Unbounded unbounded -> new Parsed.Unparseable("比较符后面必须跟版本号: " + token);
                case VersionEndpoint.Malformed malformed -> new Parsed.Unparseable("版本号不是点分数字: " + token);
            };
        }

        /** {@code ~1.2} 等价于 {@code >=1.2 <1.3}；{@code ^1.2} 等价于 {@code >=1.2 <2.0}。 */
        private static Parsed tildeOrCaret(String rest, String marker) {
            return switch (endpointOf(rest)) {
                case VersionEndpoint.Value value -> {
                    List<Integer> segments = value.version().segments();
                    List<Integer> upper = marker.equals("~")
                            ? List.of(segments.get(0), segments.size() > 1 ? segments.get(1) + 1 : 1)
                            : List.of(segments.get(0) + 1);
                    yield new Parsed.Accepted(new SemverRange(List.of(
                            new Comparator(Operator.GREATER_OR_EQUAL, value.version()),
                            new Comparator(Operator.LESS, Version.release(upper)))));
                }
                case VersionEndpoint.Unbounded unbounded -> new Parsed.Unparseable("比较符后面必须跟版本号: " + marker);
                case VersionEndpoint.Malformed malformed ->
                        new Parsed.Unparseable(marker + " 后的版本号不是点分数字: " + marker + rest);
            };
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

        record Interval(
                Optional<Version> lower,
                boolean lowerInclusive,
                Optional<Version> upper,
                boolean upperInclusive) {

            /**
             * 开区间端点：{@code [1.20,)} / {@code (,1.21]} 这类写法里空的一侧是「无界」，
             * 不是「等于空版本」。把空侧当 0 比会把 {@code [1.20,)} 判成不成立——
             * 那是 1.20.1 的 Forge 制品最常见的写法（geckolib / Placebo / architectury 都用它）。
             */
            boolean contains(Version version) {
                if (lower.isPresent()) {
                    int lowerOrder = version.compareTo(lower.get());
                    if (lowerOrder < 0 || (lowerOrder == 0 && !lowerInclusive)) {
                        return false;
                    }
                }
                if (upper.isPresent()) {
                    int upperOrder = version.compareTo(upper.get());
                    return upperOrder < 0 || (upperOrder == 0 && upperInclusive);
                }
                return true;
            }
        }

        @Override
        public boolean decides(Version version) {
            for (Interval interval : intervals) {
                if (interval.contains(version)) {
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
            return comma < 0
                    ? singleValue(part, body.trim(), lowerInclusive, upperInclusive)
                    : twoSided(part, body.substring(0, comma), body.substring(comma + 1), lowerInclusive, upperInclusive);
        }

        /** {@code [1.20.1]}：两端同一个版本，必须是双闭。 */
        private static Parsed singleValue(String part, String body, boolean lowerInclusive, boolean upperInclusive) {
            return switch (endpointOf(body)) {
                case VersionEndpoint.Value value -> lowerInclusive && upperInclusive
                        ? new Parsed.Accepted(new MavenRange(List.of(new Interval(
                                Optional.of(value.version()), true, Optional.of(value.version()), true))))
                        : new Parsed.Unparseable("单值 Maven 区间必须写成 [1.0]: " + part);
                case VersionEndpoint.Unbounded unbounded -> new Parsed.Unparseable("单值 Maven 区间缺版本号: " + part);
                case VersionEndpoint.Malformed malformed ->
                        new Parsed.Unparseable("Maven 单值区间的版本号不是点分数字: " + part);
            };
        }

        /** {@code [1.20,1.21)}：一侧可以为空，表示那一侧无界。 */
        private static Parsed twoSided(
                String part, String lowerText, String upperText, boolean lowerInclusive, boolean upperInclusive) {
            VersionEndpoint lower = endpointOf(lowerText);
            VersionEndpoint upper = endpointOf(upperText);
            return switch (lower) {
                case VersionEndpoint.Malformed malformed -> new Parsed.Unparseable("Maven 下界不是点分数字: " + part);
                case VersionEndpoint.Value lowerValue -> switch (upper) {
                    case VersionEndpoint.Malformed malformed ->
                            new Parsed.Unparseable("Maven 上界不是点分数字: " + part);
                    case VersionEndpoint.Value upperValue -> new Parsed.Accepted(new MavenRange(List.of(new Interval(
                            Optional.of(lowerValue.version()), lowerInclusive,
                            Optional.of(upperValue.version()), upperInclusive))));
                    case VersionEndpoint.Unbounded unbounded -> new Parsed.Accepted(new MavenRange(List.of(new Interval(
                            Optional.of(lowerValue.version()), lowerInclusive, Optional.empty(), upperInclusive))));
                };
                case VersionEndpoint.Unbounded unbounded -> switch (upper) {
                    case VersionEndpoint.Malformed malformed ->
                            new Parsed.Unparseable("Maven 上界不是点分数字: " + part);
                    case VersionEndpoint.Value upperValue -> new Parsed.Accepted(new MavenRange(List.of(new Interval(
                            Optional.empty(), lowerInclusive, Optional.of(upperValue.version()), upperInclusive))));
                    case VersionEndpoint.Unbounded boundless ->
                            new Parsed.Unparseable("Maven 区间两端都为空，没有可求值的范围: " + part);
                };
            };
        }
    }

    /**
     * 范围端点 → 身份（{@link VersionEndpoint}）。端点走与「被比较的版本」同一套归一（{@link #versionText}），因此
     * {@code 1.20.2-}（空预发布标记）读成 {@code 1.20.2}，{@code 1.21-beta.2} 读成带预发布名次的
     * {@code 1.21-beta.2}。这两条都是真实制品写过的形态：fabric-api 写 {@code >=1.20 <1.20.2-}，
     * modmenu 写 {@code >=1.19.4-}。把它们判成「读不懂」会让两个正经的 1.20.1 制品被当成
     * 「版本声明是坏的」拒掉——那是误杀，不是我们的能力缺口。
     */
    static VersionEndpoint endpointOf(String text) {
        return Optional.ofNullable(text)
                .map(String::trim)
                .filter(trimmed -> !trimmed.isEmpty())
                .map(trimmed -> trimmed.equals("*") ? new VersionEndpoint.Unbounded() : classifyEndpoint(trimmed))
                .orElseGet(VersionEndpoint.Unbounded::new);
    }

    private static VersionEndpoint classifyEndpoint(String trimmed) {
        return versionText(trimmed) instanceof VersionText.Known known
                ? new VersionEndpoint.Value(known.version())
                : new VersionEndpoint.Malformed(trimmed);
    }

    /** 端点版本；无界与写坏了都给空（调用方要区分两者时用 {@link #endpointOf}）。 */
    static Optional<Version> endpointVersion(String text) {
        return switch (endpointOf(text)) {
            case VersionEndpoint.Value value -> Optional.of(value.version());
            case VersionEndpoint.Unbounded unbounded -> Optional.empty();
            case VersionEndpoint.Malformed malformed -> Optional.empty();
        };
    }

    /** 点分数字版本号的解析；任何非数字段都算不可解析。 */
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
    }
}
