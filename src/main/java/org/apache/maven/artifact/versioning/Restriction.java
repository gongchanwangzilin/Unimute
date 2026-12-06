package org.apache.maven.artifact.versioning;

import java.util.Objects;

/**
 * 上游 {@code maven-artifact 3.8.5} 的 {@code org.apache.maven.artifact.versioning.Restriction}：
 * 版本范围里的一段 {@code [lower,upper]}。
 *
 * <p>成员按上游 {@code javap -p} 声明：{@code <init>(ArtifactVersion, boolean, ArtifactVersion, boolean)}、
 * 四个读取器、{@code containsVersion(ArtifactVersion)}、静态 {@code EVERYTHING}。
 *
 * <p>为什么由我们提供：{@code VersionRange#getRestrictions()} 返回的是这一族，而 {@code IModInfo.UNBOUNDED}
 * 要用到 {@code VersionRange}——垫片面缺一层类型，上层签名就声明不出来（与 {@link ArtifactVersion} 同一条理由）。
 */
public class Restriction {

    /** 一段什么都不限制的范围。 */
    public static final Restriction EVERYTHING = new Restriction(null, false, null, false);

    private final ArtifactVersion lowerBound;
    private final boolean lowerBoundInclusive;
    private final ArtifactVersion upperBound;
    private final boolean upperBoundInclusive;

    /** 一段范围：任一端为 {@code null} 表示那一侧不设界。 */
    public Restriction(
            ArtifactVersion lowerBound,
            boolean lowerBoundInclusive,
            ArtifactVersion upperBound,
            boolean upperBoundInclusive) {
        this.lowerBound = lowerBound;
        this.lowerBoundInclusive = lowerBoundInclusive;
        this.upperBound = upperBound;
        this.upperBoundInclusive = upperBoundInclusive;
    }

    public ArtifactVersion getLowerBound() {
        return lowerBound;
    }

    public boolean isLowerBoundInclusive() {
        return lowerBoundInclusive;
    }

    public ArtifactVersion getUpperBound() {
        return upperBound;
    }

    public boolean isUpperBoundInclusive() {
        return upperBoundInclusive;
    }

    /** 版本是否落在这段范围内（两端按上下界与开闭各判一次）。 */
    public boolean containsVersion(ArtifactVersion version) {
        Objects.requireNonNull(version, "version");
        if (lowerBound != null) {
            int comparison = lowerBound.compareTo(version);
            if (comparison > 0 || (comparison == 0 && !lowerBoundInclusive)) {
                return false;
            }
        }
        if (upperBound != null) {
            int comparison = upperBound.compareTo(version);
            if (comparison < 0 || (comparison == 0 && !upperBoundInclusive)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return (lowerBoundInclusive ? "[" : "(")
                + (lowerBound == null ? "" : lowerBound.toString())
                + ","
                + (upperBound == null ? "" : upperBound.toString())
                + (upperBoundInclusive ? "]" : ")");
    }
}
