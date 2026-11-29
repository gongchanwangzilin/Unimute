package org.apache.maven.artifact.versioning;

/**
 * Maven 版本号的解析结果（上游 {@code maven-artifact 3.8.5} 的
 * {@code org.apache.maven.artifact.versioning.ArtifactVersion}）。
 *
 * <h2>为什么这个类型由我们自己提供</h2>
 *
 * <p>{@code mixinextras-forge-0.4.1.jar} 的字节里带着它的描述符，而运行期只按我们提供的面作答。
 * 缺它的时候入口点是 {@code MOD_CLASS_UNRESOLVED}（{@code NoClassDefFoundError:
 * org/apache/maven/artifact/versioning/ArtifactVersion}），症状看着像模组坏了，其实是我们的垫片面不够。
 *
 * <h2>上游语义（照 3.8.5 抄，未实现的成员不返回假值）</h2>
 *
 * <p>这是一个<b>接口</b>：上游的默认实现是 {@code DefaultArtifactVersion}，做版本串的解析与比较。
 * 这里只提供接口本身——它足以让引用它的字节解析到类型；谁真的需要实例，必须由提供实例的一方
 * （上游库或我们后续的实现类）给出，我们<b>不</b>在这里凭空造一个「什么都答 0」的实现：
 * 那会让模组的版本比较静默走错分支，比缺类更难查。
 */
public interface ArtifactVersion extends Comparable<ArtifactVersion> {

    /** 主版本号；上游对解析不出数字的版本串答 {@code 0}。 */
    int getMajorVersion();

    /** 次版本号。 */
    int getMinorVersion();

    /** 增量版本号。 */
    int getIncrementalVersion();

    /** 构建号：上游只在版本串里出现 {@code -buildN} 这类形态时非零。 */
    int getBuildNumber();

    /** 限定词（{@code -SNAPSHOT}、{@code -rc1} 这类），没有时是空串。 */
    String getQualifier();

    /** 重新解析一个版本串：上游的实现会把上一次的解析结果整个替换掉。 */
    void parseVersion(String version);
}
