package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * 纯数字限定符（Maven 语义）：{@code 3.0.0-0} 是「含所有预发布」的下界写法，不是「读不懂」。
 *
 * <p>真实制品：{@code trinkets-3.7.2.jar} 必需依赖 {@code cardinal-components-base >=3.0.0-0}，
 * 在场版本 {@code 5.2.0}。此前整段判成 {@code Unparseable} → {@code CAPABILITY_GAP/DEPENDENCY_RANGE_UNPARSEABLE}
 * → 整件 {@code REFUSED}：正常模组被我们拒，**误杀方向**。
 *
 * <p>判据两条，缺一条就不成立：① 数值预发布**早于**同核心的发行版（{@code -0} < {@code 3.0.0}），
 * 所以 {@code >=3.0.0-0} 接受 {@code 3.0.0} 及以后；② 数值之间**按数值比**（{@code -2} < {@code -10} 不成立，
 * 字典序会说反）。四组边界各自成对：接受的一侧与拒绝的一侧都要断言，只测一侧等于把判据写成常量。
 */
class VersionRangePrereleaseTest {

    @Test
    void numericPrereleaseLowerBoundAcceptsTheReleaseAndRejectsOlderCore() {
        assertEquals(VersionRange.Match.MATCHES, evaluate(">=3.0.0-0", "3.0.0"),
                "-0 早于 3.0.0，所以 >=3.0.0-0 必须接受 3.0.0");
        assertEquals(VersionRange.Match.MATCHES, evaluate(">=3.0.0-0", "3.0.1"));
        assertEquals(VersionRange.Match.MATCHES, evaluate(">=3.0.0-0", "5.2.0"),
                "trinkets 的真实形态：在场 5.2.0 落在 >=3.0.0-0 里");
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, evaluate(">=3.0.0-0", "2.9.9"),
                "核心更低就是不在区间内，下界不是「什么都放」");
    }

    @Test
    void strictGreaterThanANumericPrereleaseExcludesThatVeryPrerelease() {
        assertEquals(VersionRange.Match.MATCHES, evaluate(">3.0.0-0", "3.0.0"),
                "发行版大于同核心的预发布");
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, evaluate(">3.0.0-0", "3.0.0-0"),
                "严格大于必须排除端点本身");
    }

    @Test
    void mavenIntervalWithNumericPrereleaseLowerBound() {
        assertEquals(VersionRange.Match.MATCHES, evaluate("[3.0.0-0,3.1)", "3.0.5"));
        assertEquals(VersionRange.Match.MATCHES, evaluate("[3.0.0-0,3.1)", "3.0.0-0"),
                "闭下界的端点本身必须落在区间内");
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, evaluate("[3.0.0-0,3.1)", "3.1"),
                "开上界的端点本身不在区间内");
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, evaluate("[3.0.0-0,3.1)", "2.9.9"));
    }

    @Test
    void bareNumericPrereleaseIsAnExactVersion() {
        assertEquals(VersionRange.Match.MATCHES, evaluate("3.0.0-0", "3.0.0-0"));
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, evaluate("3.0.0-0", "3.0.0"),
                "裸串是精确匹配：3.0.0-0 与 3.0.0 不是同一个版本");
    }

    @Test
    void numericPrereleaseOrdinalsCompareAsNumbersNotAsText() {
        assertEquals(VersionRange.Match.MATCHES, evaluate(">=3.0.0-2", "3.0.0-10"),
                "-10 > -2（按数值比）；字典序会判反");
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, evaluate(">=3.0.0-10", "3.0.0-2"),
                "-2 < -10（按数值比）；反方向同样钉住");
    }

    @Test
    void aNumericPrereleaseIsStillAPrerelease() {
        assertEquals(VersionRange.Match.MATCHES, evaluate("<3.0.0", "3.0.0-0"),
                "-0 是预发布，必须早于 3.0.0");
        assertEquals(VersionRange.Match.DOES_NOT_MATCH, evaluate(">=3.0.0", "3.0.0-0"),
                "把 -0 折成发行版就等于把预发布当正式版，这一侧必须拒绝");
    }

    private static VersionRange.Match evaluate(String range, String version) {
        return VersionRange.evaluate(range, version);
    }
}
