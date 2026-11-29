package org.apache.maven.artifact.versioning;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 上游 {@code maven-artifact 3.8.5} 的 {@code org.apache.maven.artifact.versioning.DefaultArtifactVersion}
 * （{@code javap -p} 原文：{@code <init>(String)}、{@code compareTo(ArtifactVersion)}、
 * {@code getMajorVersion/getMinorVersion/getIncrementalVersion/getBuildNumber/getQualifier}、
 * {@code parseVersion(String)}、{@code toString()}、{@code equals/hashCode}）。
 *
 * <p><b>为什么我们要自己实现它</b>：Forge 的 {@code IModInfo#getVersion()} 返回这个类型，模组拿它做版本比较
 * （语料里 mixinextras 直接 {@code new DefaultArtifactVersion(...)} 再 {@code compareTo}）。
 * 版本比较答错的后果是双向的：答高了放行不该放的制品，答低了把正常模组判成不兼容。
 *
 * <p><b>已实现</b>：解析（主/次/增量/构建号/限定词）、{@code compareTo}、{@code equals}/{@code hashCode}。
 * 比较规则照 Maven {@code ComparableVersion} 的可观察行为实现：
 * <ul>
 *   <li>版本串按 {@code .} 与 {@code -} 切词，数字段比数值，字母段比限定词；</li>
 *   <li>某一侧先耗尽时，缺位按 {@code 0}（对数字段）或空限定词（对字母段）补——所以 {@code 1.0 == 1.0.0}；</li>
 *   <li>数字段永远大于字母段，所以 {@code 1.0 > 1.0-alpha}；</li>
 *   <li>已知限定词按上游 {@code QUALIFIERS} 的顺序排：
 *       {@code alpha < beta < milestone < rc < snapshot < ""（正式版）< sp}；
 *       别名 {@code a/b/m/cr/ga/final/release} 折成上面的形态；未知限定词排在已知之后，按字典序比。</li>
 * </ul>
 *
 * <p><b>与上游的差异（写在明面上，不当成一致）</b>：Maven 的 {@code ComparableVersion} 把 {@code -} 解释为
 * 「嵌套一层列表」，我们这里退化成「同一层的分隔符」。差别只在这种形态上可见：
 * {@code 1.0-alpha-1} 与 {@code 1.0-alpha.1}——上游两者相等，我们也都得到 {@code (alpha, 1)}，结论一致；
 * 真正会分叉的是 {@code 1.0-1} 与 {@code 1.0.1}（上游不相等，我们相等）。语料里没有这种写法，
 * 这是已知边界，不是「已对齐」。
 */
public class DefaultArtifactVersion implements ArtifactVersion {

    /** 上游 {@code ComparableVersion} 的已知限定词顺序；索引越小越「旧」。 */
    private static final List<String> QUALIFIERS = List.of("alpha", "beta", "milestone", "rc", "snapshot", "", "sp");

    private String version = "";
    private int majorVersion;
    private int minorVersion;
    private int incrementalVersion;
    private int buildNumber;
    private String qualifier = "";

    public DefaultArtifactVersion(String version) {
        parseVersion(version);
    }

    @Override
    public void parseVersion(String version) {
        this.version = version == null ? "" : version;
        this.majorVersion = 0;
        this.minorVersion = 0;
        this.incrementalVersion = 0;
        this.buildNumber = 0;
        this.qualifier = "";
        int numericSlots = 0;
        for (Object token : tokenize(this.version)) {
            if (token instanceof Long number) {
                if (numericSlots == 0) {
                    majorVersion = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, number));
                } else if (numericSlots == 1) {
                    minorVersion = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, number));
                } else if (numericSlots == 2) {
                    incrementalVersion = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, number));
                }
                numericSlots++;
            } else if (qualifier.isEmpty()) {
                qualifier = (String) token;
            }
        }
        for (Object token : tokenize(this.version)) {
            if (token instanceof String text && text.startsWith("build") && text.length() > 5
                    && text.substring(5).chars().allMatch(Character::isDigit)) {
                buildNumber = Integer.parseInt(text.substring(5));
            }
        }
    }

    @Override
    public int getMajorVersion() {
        return majorVersion;
    }

    @Override
    public int getMinorVersion() {
        return minorVersion;
    }

    @Override
    public int getIncrementalVersion() {
        return incrementalVersion;
    }

    @Override
    public int getBuildNumber() {
        return buildNumber;
    }

    @Override
    public String getQualifier() {
        return qualifier;
    }

    @Override
    public int compareTo(ArtifactVersion other) {
        List<Object> mine = tokenize(version);
        List<Object> theirs = tokenize(other == null ? "" : other.toString());
        int length = Math.max(mine.size(), theirs.size());
        for (int index = 0; index < length; index++) {
            int compared = compareToken(
                    index < mine.size() ? Optional.of(mine.get(index)) : Optional.empty(),
                    index < theirs.size() ? Optional.of(theirs.get(index)) : Optional.empty());
            if (compared != 0) {
                return compared;
            }
        }
        return 0;
    }

    /**
     * 缺位补 {@code 0}（对着数字段）或空限定词（对着字母段），规则见类 javadoc。
     *
     * <p>缺位用 {@link Optional} 表达，不用 {@code null}：两边都缺等于相等这个结论由「补位后走同一个比较函数」
     * 得出（空限定词对空限定词），不需要一条「两边都没值就 0」的旁路——旁路会让「缺位」在比较里有两个出口，
     * 而两个出口里总有一个将来会跟另一个不一致。
     */
    private static int compareToken(Optional<Object> left, Optional<Object> right) {
        Object mine = left.orElseGet(() -> paddingFor(right));
        Object theirs = right.orElseGet(() -> paddingFor(left));
        if (mine instanceof Long mineNumber && theirs instanceof Long theirNumber) {
            return compareLong(mineNumber, theirNumber);
        }
        if (mine instanceof Long) {
            return 1;
        }
        if (theirs instanceof Long) {
            return -1;
        }
        return compareQualifier((String) mine, (String) theirs);
    }

    /** 对照方是数字段时补 {@code 0}，其余补空限定词；两边都缺时按空限定词比，结果为相等。 */
    private static Object paddingFor(Optional<Object> counterpart) {
        return counterpart.filter(Long.class::isInstance).map(ignored -> (Object) Long.valueOf(0L)).orElse("");
    }

    private static int compareLong(long left, long right) {
        return Long.compare(left, right);
    }

    private static int compareQualifier(String left, String right) {
        String mine = normalize(left);
        String theirs = normalize(right);
        int mineRank = QUALIFIERS.indexOf(mine);
        int theirsRank = QUALIFIERS.indexOf(theirs);
        if (mineRank >= 0 && theirsRank >= 0) {
            return Integer.compare(mineRank, theirsRank);
        }
        if (mineRank >= 0) {
            return -1;
        }
        if (theirsRank >= 0) {
            return 1;
        }
        return mine.compareTo(theirs);
    }

    private static String normalize(String qualifier) {
        String lower = qualifier.toLowerCase(java.util.Locale.ROOT);
        return switch (lower) {
            case "a" -> "alpha";
            case "b" -> "beta";
            case "m" -> "milestone";
            case "cr" -> "rc";
            case "ga", "final", "release" -> "";
            default -> lower;
        };
    }

    /** 切词：{@code .} 与 {@code -} 都当分隔符，数字段给 {@code Long}、字母段给 {@code String}。 */
    private static List<Object> tokenize(String version) {
        List<Object> tokens = new ArrayList<>();
        StringBuilder buffer = new StringBuilder();
        boolean digits = false;
        for (int index = 0; index < version.length(); index++) {
            char current = version.charAt(index);
            if (current == '.' || current == '-') {
                flush(buffer, digits, tokens);
                digits = false;
                continue;
            }
            boolean isDigit = Character.isDigit(current);
            if (!buffer.isEmpty() && isDigit != digits) {
                flush(buffer, digits, tokens);
            }
            digits = isDigit;
            buffer.append(current);
        }
        flush(buffer, digits, tokens);
        return tokens;
    }

    private static void flush(StringBuilder buffer, boolean digits, List<Object> tokens) {
        if (buffer.isEmpty()) {
            return;
        }
        String text = buffer.toString();
        buffer.setLength(0);
        if (digits) {
            tokens.add(Long.parseLong(text));
        } else {
            tokens.add(text);
        }
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof DefaultArtifactVersion that && version.equals(that.version);
    }

    @Override
    public int hashCode() {
        return version.hashCode();
    }

    @Override
    public String toString() {
        return version;
    }
}
