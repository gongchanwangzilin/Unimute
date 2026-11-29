package net.fabricmc.loader.api;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code SemanticVersion} 面（类型由我们提供）。
 *
 * <p>语义按上游保留：主版本号按段比较（{@code 1.20.1} &lt; {@code 1.21}），预发布键与构建键各自可读，
 * 通配段在比较时视为「小于任何具体值」。
 *
 * <p>未实现：无。实现见 {@code dev.unimute.host.FabricModIndex.SemanticVersionValue}。
 */
public interface SemanticVersion extends Version {

    /** 通配段的值：上游用它表示 {@code 1.20.x} 里的 {@code x}。 */
    int COMPONENT_WILDCARD = Integer.MIN_VALUE;

    int getVersionComponentCount();

    int getVersionComponent(int position);

    java.util.Optional<String> getPrereleaseKey();

    java.util.Optional<String> getBuildKey();

    boolean hasWildcard();

    default int compareTo(SemanticVersion other) {
        return compareTo((Version) other);
    }

    static SemanticVersion parse(String string) throws VersionParsingException {
        return dev.unimute.host.FabricModIndex.parseVersion(string);
    }
}
