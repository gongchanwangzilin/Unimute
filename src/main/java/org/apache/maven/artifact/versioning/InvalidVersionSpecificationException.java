package org.apache.maven.artifact.versioning;

/**
 * 上游 {@code maven-artifact 3.8.5} 的 {@code org.apache.maven.artifact.versioning.InvalidVersionSpecificationException}
 * （{@code extends Exception}，{@code <init>(String)}）。
 *
 * <p>与 {@link ArtifactVersion} 同一条理由：{@code VersionRange#createFromVersionSpec} 的签名里带着它，
 * 缺这个类型就声明不出上游的 {@code IModInfo.UNBOUNDED}。它是一个受检异常，语义就是「这段范围规格读不懂」——
 * 谁捕到它都该拒绝，而不是当成「没有限制」。
 */
public class InvalidVersionSpecificationException extends Exception {

    private static final long serialVersionUID = 1L;

    /** 上游唯一的构造器：一句话说明哪段规格读不懂。 */
    public InvalidVersionSpecificationException(String message) {
        super(message);
    }
}
