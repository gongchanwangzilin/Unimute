package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.InvalidVersionSpecificationException;
import org.apache.maven.artifact.versioning.Restriction;
import org.apache.maven.artifact.versioning.VersionRange;
import org.junit.jupiter.api.Test;

/**
 * 我们提供的 {@code org.apache.maven.artifact.versioning.VersionRange} 的语义。
 *
 * <p>上游成员表来自 {@code maven-artifact-3.8.5.jar} 的 {@code javap -p}（构造函数私有；工厂是
 * {@code createFromVersionSpec} / {@code createFromVersion}；读取器 {@code getRecommendedVersion} /
 * {@code getRestrictions} / {@code hasRestrictions} / {@code containsVersion}）。
 *
 * <p>为什么这条判据值得单独写：这个类型的唯一用途是**决定放不放行**。把读不懂的范围折成「满足一切」，
 * 就是把一次拒绝变成一次放行——所以下面既有「该放的放」，也有「读不懂就抛」。
 */
class VersionRangeShimTest {

    @Test
    void emptySpecIsUnboundedAndMatchesEverything() throws Exception {
        VersionRange range = VersionRange.createFromVersionSpec("");
        assertFalse(range.hasRestrictions(), "空规格串 = 无任何限制（上游 IModInfo.UNBOUNDED 就取这个值）");
        assertNull(range.getRecommendedVersion());
        assertTrue(range.containsVersion(new DefaultArtifactVersion("0.0.1")));
        assertTrue(range.containsVersion(new DefaultArtifactVersion("47.4.28")));
    }

    @Test
    void halfOpenAndClosedIntervalsFollowMavenSemantics() throws Exception {
        VersionRange halfOpen = VersionRange.createFromVersionSpec("[1.20.1,1.21)");
        assertTrue(halfOpen.containsVersion(new DefaultArtifactVersion("1.20.1")), "左闭：下界本身在内");
        assertTrue(halfOpen.containsVersion(new DefaultArtifactVersion("1.20.6")));
        assertFalse(halfOpen.containsVersion(new DefaultArtifactVersion("1.21")), "右开：上界本身在外");
        assertFalse(halfOpen.containsVersion(new DefaultArtifactVersion("1.20.0")));

        VersionRange closed = VersionRange.createFromVersionSpec("[1.0,2.0]");
        assertTrue(closed.containsVersion(new DefaultArtifactVersion("2.0")));

        VersionRange open = VersionRange.createFromVersionSpec("(1.0,2.0)");
        assertFalse(open.containsVersion(new DefaultArtifactVersion("1.0")));
        assertFalse(open.containsVersion(new DefaultArtifactVersion("2.0")));
        assertTrue(open.containsVersion(new DefaultArtifactVersion("1.5")));
    }

    @Test
    void halfBoundedRangesAreNotReadAsUnboundedOnTheWrongSide() throws Exception {
        VersionRange atLeast = VersionRange.createFromVersionSpec("[1.20.1,)");
        assertTrue(atLeast.hasRestrictions(), "开上界仍然是限制，不许被折成「无限制」");
        assertTrue(atLeast.containsVersion(new DefaultArtifactVersion("47.4.28")));
        assertFalse(atLeast.containsVersion(new DefaultArtifactVersion("1.20.0")));

        VersionRange atMost = VersionRange.createFromVersionSpec("(,1.20.1]");
        assertTrue(atMost.containsVersion(new DefaultArtifactVersion("1.0")));
        assertTrue(atMost.containsVersion(new DefaultArtifactVersion("1.20.1")));
        assertFalse(atMost.containsVersion(new DefaultArtifactVersion("1.20.2")));
    }

    @Test
    void commaSeparatedUnionsMatchIfAnyClauseMatches() throws Exception {
        VersionRange union = VersionRange.createFromVersionSpec("[1.0,1.1),[2.0,2.1)");
        assertTrue(union.containsVersion(new DefaultArtifactVersion("1.0.5")));
        assertTrue(union.containsVersion(new DefaultArtifactVersion("2.0.5")));
        assertFalse(union.containsVersion(new DefaultArtifactVersion("1.5")));
    }

    @Test
    void singlePointAndRecommendedVersionAreDistinct() throws Exception {
        VersionRange single = VersionRange.createFromVersionSpec("[1.0]");
        assertTrue(single.containsVersion(new DefaultArtifactVersion("1.0")));
        assertFalse(single.containsVersion(new DefaultArtifactVersion("1.0.1")));

        VersionRange recommended = VersionRange.createFromVersion("1.0");
        assertFalse(recommended.hasRestrictions(), "推荐版本不是限制");
        assertEquals("1.0", recommended.getRecommendedVersion().toString());
        assertTrue(recommended.containsVersion(new DefaultArtifactVersion("1.0")));
        assertFalse(recommended.containsVersion(new DefaultArtifactVersion("2.0")), "与推荐版本不等即不在范围内");
    }

    @Test
    void unreadableSpecificationThrowsInsteadOfMatchingEverything() {
        assertThrows(InvalidVersionSpecificationException.class, () -> VersionRange.createFromVersionSpec("1.0"));
        assertThrows(InvalidVersionSpecificationException.class, () -> VersionRange.createFromVersionSpec("[1.0"));
        assertThrows(InvalidVersionSpecificationException.class, () -> VersionRange.createFromVersionSpec("[]"));
        assertThrows(InvalidVersionSpecificationException.class, () -> VersionRange.createFromVersionSpec("(,)"));
    }

    @Test
    void restrictionEverythingcontainsEveryVersion() {
        assertTrue(Restriction.EVERYTHING.containsVersion(new DefaultArtifactVersion("0")));
        assertTrue(Restriction.EVERYTHING.containsVersion(new DefaultArtifactVersion("999.999")));
    }

    @Test
    void restrictionsAreExposedWithoutBeingMutable() throws Exception {
        VersionRange range = VersionRange.createFromVersionSpec("[1.0,2.0)");
        List<Restriction> restrictions = range.getRestrictions();
        assertEquals(1, restrictions.size());
        assertThrows(UnsupportedOperationException.class, () -> restrictions.add(Restriction.EVERYTHING),
                "范围是只读取值：模组拿去加一条就等于改了我们的判定");
    }
}
