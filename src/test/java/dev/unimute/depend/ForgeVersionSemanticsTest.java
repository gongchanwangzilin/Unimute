package dev.unimute.depend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Forge/NeoForge 版本字符串的限定符语义：构建标记不参与排序、预发布排在发行版之前、判不了就说不确定。
 *
 * <p>这三条是裁定的判据（不是偏好）：误杀真实制品（{@code 1.5.3-forge+mc1.20.1} 被 {@code [1.5.3,)} 拒）
 * 与误放（{@code 1.5.3-beta} 被当发行版）都是回归。
 */
class ForgeVersionSemanticsTest {

    @Test
    void buildMetadataAndLoaderSuffixDoNotAffectOrdering() {
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.5.3,)", "1.5.3-forge+mc1.20.1"),
                "构建元数据 +mc1.20.1 与 -forge 都不参与排序，1.5.3-forge 就是 1.5.3");
    }

    @Test
    void prereleaseIsEarlierThanTheRelease() {
        assertEquals(
                VersionRange.Match.DOES_NOT_MATCH,
                VersionRange.evaluate("[1.5.3,)", "1.5.3-beta"),
                "1.5.3-beta 早于 1.5.3，不落在 [1.5.3,) 内");
        assertEquals(
                VersionRange.Match.DOES_NOT_MATCH,
                VersionRange.evaluate("[1.5.3,)", "1.5.3-rc1"),
                "rc1 同样是预发布，也是不满足");
    }

    @Test
    void unknownQualifierIsUncertainNotSatisfied() {
        assertEquals(
                VersionRange.Match.UNCERTAIN,
                VersionRange.evaluate("[1.5.3,)", "1.5.3-vegas"),
                "vegas 既不是构建标记也不是预发布关键字，只能说不确定");
    }

    @Test
    void plainVersionsStillMatch() {
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.20,)", "1.20.1"),
                "点分数字版本的判定不变");
        assertTrue(VersionRange.matches("[1.20,)", "1.20.1"), "matches 在 MATCHES 时仍为 true");
    }

    @Test
    void exclusiveUpperBoundIsExcluded() {
        assertEquals(
                VersionRange.Match.DOES_NOT_MATCH,
                VersionRange.evaluate("[1.21,1.21.1)", "1.21.1"),
                "上界不含");
    }

    @Test
    void oneMatchingClauseOfADisjunctionIsEnough() {
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.5.3,2.0) || [3.0,4.0)", "1.7.0"),
                "析取里任一子句命中即命中");
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.5.3,2.0) || [3.0,4.0)", "3.2.1-forge+mc1.20.1"),
                "析取的第二个子句命中带构建标记的版本");
        assertEquals(
                VersionRange.Match.UNCERTAIN,
                VersionRange.evaluate("[1.5.3,2.0) || [3.0,4.0)", "1.0.0-vegas"),
                "都不命中、且有子句判不了时，结论是不确定");
    }

    @Test
    void unparseableRangeIsUncertain() {
        assertEquals(
                VersionRange.Match.UNCERTAIN,
                VersionRange.evaluate("1.2.beta", "1.2.0"),
                "范围本身解析不了也是不确定，不是不满足");
    }

    // ---------------------------------------------------------------- 真实制品（两正两负）

    @Test
    void realArtifactVersionsThatAlreadyMatchedKeepMatching() {
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.9.63,)", "1.9.67"),
                "1.9.67 对 [1.9.63,) 本来就成立，改动后必须仍然成立");
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.4.1,)", "1.4.1"),
                "1.4.1 对 [1.4.1,) 本来就成立（下界含），改动后必须仍然成立");
    }

    @Test
    void hotfixIsABuildMarkerNotAPrerelease() {
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.1.2,)", "1.2.1-hotfix1"),
                "hotfix 是同一发行版内的修补标记，不改变版本高低，1.2.1-hotfix1 就是 1.2.1");
    }

    @Test
    void forgeBuildSuffixOnARealModVersionMatches() {
        assertEquals(
                VersionRange.Match.MATCHES,
                VersionRange.evaluate("[1.5.3,)", "1.5.3-forge+mc1.20.1"),
                "真实 Forge 制品 1.5.3-forge+mc1.20.1 对 [1.5.3,) 必须成立（此前的误杀）");
    }
}
