package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 真实制品写过的范围形态，一条用例钉一个。
 *
 * <p>取的是语料里实际出现的原文（括号里是制品名）：{@code >=1.20 <1.20.2-}（fabric-api-0.92.12）、
 * {@code >=1.19.4-}（modmenu-7.2.2）、{@code >=1.21-}（cloth-config-15.0.140-fabric）、
 * {@code 1.20.x}（krypton-0.2.3）、{@code >=1.21-beta.2}（modmenu-11.0.5）、
 * {@code [1,)}（cloth-config-15.0.140-neoforge）。
 *
 * <p><b>为什么这组用例值得单独立文件</b>：端点的「空预发布标记」（尾随 {@code -}）曾经让两个正经的
 * 1.20.1 制品被判成「版本声明语法坏了」——那不是我们的能力缺口，是把正常模组判死的误杀。
 * 误杀的代价比缺口高一个量级：玩家看到的是「这个模组有问题」，而我们看到的是自己报的码。
 */
class VersionRangePredicateSyntaxTest {

    /**
     * 尾随 {@code -} 是 Fabric 的空预发布标记，等价于不带标记：{@code <1.20.2-} 仍是「小于 1.20.2」。
     *
     * <p>钉两个方向：1.20.1 必须落在范围内（否则 fabric-api 被误杀），1.20.2 必须落在范围外
     * （否则「小于」被读成「小于等于」，1.21 的制品会从这个口子混进来）。
     */
    @Test
    void emptyPrereleaseMarkerKeepsTheBoundExclusive() {
        assertTrue(VersionRange.matches(">=1.20 <1.20.2-", "1.20.1"), "1.20.1 必须满足 >=1.20 <1.20.2-");
        assertEquals(false, VersionRange.matches(">=1.20 <1.20.2-", "1.20.2"), "上界仍然是不含的");
        assertTrue(VersionRange.matches(">=1.19.4-", "1.20.1"), "下界的空标记不影响比较");
    }

    /** 端点带预发布名次时按名次比较：{@code >=1.21-beta.2} 必须接受 1.21.1。 */
    @Test
    void prereleaseEndpointComparesByRank() {
        assertTrue(VersionRange.matches(">=1.21-beta.2", "1.21.1"), "1.21.1 晚于 1.21-beta.2");
        assertEquals(false, VersionRange.matches(">=1.21-beta.2", "1.20.1"), "1.20.1 早于 1.21-beta.2");
    }

    /** 1.21 线的范围必须拒绝 1.20.1：闸门要能挡住「你装了别的版本」。 */
    @Test
    void newMinorLineDoesNotAcceptOurTarget() {
        assertEquals(false, VersionRange.matches(">=1.21-", "1.20.1"));
        assertEquals(false, VersionRange.matches("~1.21 <1.21.2", "1.20.1"));
        assertEquals(false, VersionRange.matches("[1.21,1.21.1]", "1.20.1"));
    }

    /** Maven 的开下界（{@code [1,)}）是恒真区间，不是「解析不了」。 */
    @Test
    void openLowerBoundMavenRangeMatchesAnythingAbove() {
        assertTrue(VersionRange.matches("[1,)", "1.20.1"));
        assertTrue(VersionRange.matches("(,1.20.1]", "1.20.1"));
    }

    /**
     * 语法就是坏的：必须报「解析不了」，<b>不许</b>报「不满足」。
     *
     * <p>两者在报表里是两栏——一个是制品写坏了值，一个是制品要别的版本。混在一起，
     * 「我们没实现某种写法」就永远归不了零。
     */
    @Test
    void brokenSyntaxIsReportedAsUnparseableNotAsMismatch() {
        assertNull(VersionRange.matchesOrNull("[garbage]", "1.20.1"), "非版本串必须判「解析不了」");
        assertNull(VersionRange.matchesOrNull("[1.20.1,", "1.20.1"), "缺右括号必须判「解析不了」");
        assertEquals(VersionRange.Match.UNCERTAIN, VersionRange.evaluate("[garbage]", "1.20.1"));
    }

    /** 通配与任意版本：{@code 1.20.x} 与 {@code *} 都不是「解析不了」。 */
    @Test
    void wildcardsAreEvaluable() {
        assertTrue(VersionRange.matches("1.20.x", "1.20.1"));
        assertTrue(VersionRange.matches("*", "1.20.1"));
        assertTrue(VersionRange.matches("~1.20.1", "1.20.1"));
        assertTrue(VersionRange.matches(">1.18", "1.20.1"));
    }

    /** 端点归一后必须带预发布名次，而不是被削成发行版。 */
    @Test
    void endpointKeepsPrereleaseRank() {
        VersionRange.Version endpoint = VersionRange.endpointVersion("1.21-beta.2").orElseThrow();
        assertEquals(-5, endpoint.prereleaseRank(), "beta 的名次是 -5");
        assertEquals(2, endpoint.prereleaseNumber(), "beta.2 的序号是 2");
        assertEquals(0, VersionRange.endpointVersion("1.20.2-").orElseThrow().prereleaseRank(),
                "空预发布标记按发行版算");
    }
}
