package net.fabricmc.loader.api;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code Version} 面（唯一主导原则：上游 jar 不进运行期，类型由我们提供）。
 *
 * <p>语义按上游保留：{@link #getFriendlyString()} 返回声明时的原样字符串，不规范化；比较走
 * {@link Comparable}（由 {@link SemanticVersion} 给出实现）。
 *
 * <p>未实现：无。这个接口只有两个成员，两个都真的能答。
 */
public interface Version extends Comparable<Version> {

    String getFriendlyString();

    /**
     * 解析版本串。
     *
     * <p>只做我们真的会做的事：能解析就返回语义版本，解析不了抛 {@link VersionParsingException}——
     * **不返回一个「差不多」的版本**，那会让模组的版本判断按假数据分支。
     */
    static Version parse(String string) throws VersionParsingException {
        // 唯一实现：宿主的版本解析（与依赖求值同一套版本串语义）。这里不另写一份。
        return dev.unimute.host.FabricModIndex.parseVersion(string);
    }
}
