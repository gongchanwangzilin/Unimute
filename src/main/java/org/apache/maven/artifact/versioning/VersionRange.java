package org.apache.maven.artifact.versioning;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * 上游 {@code maven-artifact 3.8.5} 的 {@code org.apache.maven.artifact.versioning.VersionRange}。
 *
 * <p><b>为什么由我们提供</b>：{@code IModInfo.UNBOUNDED} 与 {@code IModInfo.ModVersion#getVersionRange()}
 * 的描述符里都是这个类型（语料里 mixinextras / flywheel 拿它做版本判定）；缺它，上游那两个签名就声明不出来。
 * 与 {@link ArtifactVersion} 是同一条理由，不是「顺手补一个」。
 *
 * <h2>已实现（照 Maven 语义）</h2>
 *
 * <ul>
 *   <li>空规格串 = 无推荐版本、无限制（{@link #hasRestrictions()} 为 {@code false}）——这正是上游
 *       {@code IModInfo.UNBOUNDED} 的取值方式；</li>
 *   <li>区间：{@code [1.0,2.0)}、{@code (1.0,2.0]}、{@code [1.0,2.0]}、{@code (1.0,2.0)}、
 *       开区间 {@code [1.0,)} 与 {@code (,2.0]}，以及逗号并列的并集（任一满足即可）；</li>
 *   <li>单点 {@code [1.0]}、推荐版本 {@link #createFromVersion(String)}。</li>
 * </ul>
 *
 * <h2>读不懂就抛，不当成「没有限制」</h2>
 *
 * <p>{@link #createFromVersionSpec(String)} 遇到不认识的形态抛 {@link InvalidVersionSpecificationException}。
 * 把读不懂的范围折成「满足一切」，等于把一次拒绝变成一次放行——那正是本项目反复出现的那类静默错误。
 */
public class VersionRange {

    private final ArtifactVersion recommendedVersion;
    private final List<Restriction> restrictions;

    private VersionRange(ArtifactVersion recommendedVersion, List<Restriction> restrictions) {
        this.recommendedVersion = recommendedVersion;
        this.restrictions = restrictions == null ? null : List.copyOf(restrictions);
    }

    /** 只有一个推荐版本、不限制上下界（上游 {@code createFromVersion} 的语义）。 */
    public static VersionRange createFromVersion(String version) {
        return new VersionRange(new DefaultArtifactVersion(Objects.requireNonNull(version, "version")), null);
    }

    /**
     * 按 Maven 的范围语法建一个范围。空串表示无任何限制。
     *
     * @throws InvalidVersionSpecificationException 规格读不懂（缺括号、上下界都空还带逗号等）
     */
    public static VersionRange createFromVersionSpec(String spec) throws InvalidVersionSpecificationException {
        Objects.requireNonNull(spec, "spec");
        String trimmed = spec.trim();
        if (trimmed.isEmpty()) {
            return new VersionRange(null, null);
        }
        List<Restriction> parsed = new ArrayList<>();
        for (String clause : splitOnTopLevelCommas(trimmed)) {
            parsed.add(parseClause(clause));
        }
        return new VersionRange(null, List.copyOf(parsed));
    }

    public ArtifactVersion getRecommendedVersion() {
        return recommendedVersion;
    }

    /** 范围内的各段；{@code null} 表示这一段根本没有下界。 */
    public List<Restriction> getRestrictions() {
        return restrictions == null ? null : Collections.unmodifiableList(restrictions);
    }

    /** 有没有上下界限制。空规格串答 {@code false}。 */
    public boolean hasRestrictions() {
        return restrictions != null && !restrictions.isEmpty();
    }

    /** 版本是否落在这个范围里；无限制的范围恒真。 */
    public boolean containsVersion(ArtifactVersion version) {
        Objects.requireNonNull(version, "version");
        if (!hasRestrictions()) {
            if (recommendedVersion == null) {
                return true;
            }
            return recommendedVersion.compareTo(version) == 0;
        }
        for (Restriction restriction : restrictions) {
            if (restriction.containsVersion(version)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public String toString() {
        if (!hasRestrictions()) {
            return recommendedVersion == null ? "(,)" : recommendedVersion.toString();
        }
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < restrictions.size(); index++) {
            if (index > 0) {
                text.append(',');
            }
            text.append(restrictions.get(index));
        }
        return text.toString();
    }

    private static List<String> splitOnTopLevelCommas(String spec) {
        List<String> clauses = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int index = 0; index < spec.length(); index++) {
            char character = spec.charAt(index);
            if (character == '[' || character == '(') {
                depth++;
            } else if (character == ']' || character == ')') {
                depth--;
            } else if (character == ',' && depth == 0) {
                clauses.add(spec.substring(start, index));
                start = index + 1;
            }
        }
        clauses.add(spec.substring(start));
        return clauses;
    }

    private static Restriction parseClause(String clause) throws InvalidVersionSpecificationException {
        String text = clause.trim();
        if (text.length() < 2) {
            throw new InvalidVersionSpecificationException("范围片段太短，读不懂: '" + clause + "'");
        }
        char open = text.charAt(0);
        char close = text.charAt(text.length() - 1);
        if ((open != '[' && open != '(') || (close != ']' && close != ')')) {
            throw new InvalidVersionSpecificationException("范围片段缺括号，读不懂: '" + clause + "'");
        }
        String body = text.substring(1, text.length() - 1);
        int comma = body.indexOf(',');
        if (comma < 0) {
            if (open != '[' || close != ']' || body.isBlank()) {
                throw new InvalidVersionSpecificationException("单点范围必须写成 [版本]: '" + clause + "'");
            }
            DefaultArtifactVersion single = new DefaultArtifactVersion(body.trim());
            return new Restriction(single, true, single, true);
        }
        String lower = body.substring(0, comma).trim();
        String upper = body.substring(comma + 1).trim();
        boolean noLower = lower.isEmpty();
        boolean noUpper = upper.isEmpty();
        if (noLower && noUpper && open == '[' && close == ']') {
            return Restriction.EVERYTHING;
        }
        if (noLower && noUpper) {
            throw new InvalidVersionSpecificationException("上下界都空且不是 [ , ]，读不懂: '" + clause + "'");
        }
        return new Restriction(
                noLower ? null : new DefaultArtifactVersion(lower),
                open == '[',
                noUpper ? null : new DefaultArtifactVersion(upper),
                close == ']');
    }
}
