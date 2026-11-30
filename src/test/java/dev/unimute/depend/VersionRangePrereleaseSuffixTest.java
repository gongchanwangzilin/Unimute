package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * 预发布端点带分段时能求值，而核心版本的元组一个都不许被截断。
 *
 * <p>两条用例来自主导者 2026-11-30 的反问：`alpha.19.38.b` 这种「关键字 + 多段流水号」只允许在
 * <b>预发布/构建后缀</b>这一截做截断（次序只依赖「任何预发布都早于同核心的发行版」），
 * 核心段（{@code 1.20.1} 与 {@code 1.20} 是两个不同目标）必须逐段全量比较。
 *
 * <p>实体制品依据：{@code fabric-api-0.92.12+1.20.1.jar} 的内嵌模块把 Minecraft 范围写成
 * {@code >=1.15-alpha.19.38.b}、{@code >1.19-alpha.22.11.a}，修前被判「读不懂」→ 6 层内嵌件整块跳过
 * （其中正含 {@code fabric-command-api-v2}，连带 {@code fabric-command-api-v1} 的必需依赖落空）。
 */
class VersionRangePrereleaseSuffixTest {

    /** 分段流水号的预发布端点必须可求值：核心段仍是全量比较，低于 1.15 的版本不许被放进来。 */
    @Test
    void segmentedPrereleaseEndpointIsEvaluable() {
        assertEquals(VersionRange.Match.MATCHES, VersionRange.evaluate(">=1.15-alpha.19.38.b", "1.20.1"));
        assertEquals(VersionRange.Match.MATCHES, VersionRange.evaluate(">1.19-alpha.22.11.a", "1.20.1"));
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, VersionRange.evaluate(">=1.15-alpha.19.38.b", "1.14.4"));
        assertEquals(VersionRange.Match.MATCHES, VersionRange.evaluate(">=1.20.0-beta.1", "1.20.0"));
    }

    /** 核心段不许被抹平：{@code [1.20,1.21)} 的上界仍然不含 1.21 / 1.21.0，{@code [1.20.1]} 不接受 1.20。 */
    @Test
    void coreSegmentsAreNeverTruncated() {
        assertEquals(VersionRange.Match.MATCHES, VersionRange.evaluate("[1.20,1.21)", "1.20.1"));
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, VersionRange.evaluate("[1.20,1.21)", "1.21"));
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, VersionRange.evaluate("[1.20,1.21)", "1.21.0"));
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, VersionRange.evaluate("[1.20.1]", "1.20"));
        assertEquals(VersionRange.Match.MATCHES, VersionRange.evaluate("[1.20.1]", "1.20.1"));
    }
}
