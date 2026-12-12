package net.minecraftforge.common.util;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.apache.maven.artifact.versioning.VersionRange;
import org.junit.jupiter.api.Test;

/**
 * 两个方向：实现了的那个成员给出上游那一句（`toString()`），没实现的那四个给出带码的拒绝而不是空串或英文硬编码。
 */
class MavenVersionStringHelperTest {

    @Test
    void artifactVersionUsesTheVersionsOwnToString() {
        DefaultArtifactVersion version = new DefaultArtifactVersion("47.4.28");
        assertTrue(MavenVersionStringHelper.artifactVersionToString(version).equals(version.toString()),
                "上游体就是 version.toString()：实际=" + MavenVersionStringHelper.artifactVersionToString(version));
    }

    @Test
    void unimplementedMembersRefuseWithTheGapCode() {
        UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class,
                () -> MavenVersionStringHelper.restrictionToString(null));
        String message = String.valueOf(thrown.getMessage());
        assertTrue(message.contains("SHIM_MEMBER_UNIMPLEMENTED"), "消息必须带缺口码，实际=" + message);
        assertTrue(message.contains("restrictionToString"), "消息必须点名成员，实际=" + message);
        assertTrue(message.contains("ForgeI18n"), "消息必须点名缺的能力，实际=" + message);
    }

    @Test
    void rangeHelperAlsoRefuses() {
        UnsupportedOperationException thrown = assertThrows(UnsupportedOperationException.class,
                () -> MavenVersionStringHelper.versionRangeToString(VersionRange.createFromVersion("1.0")));
        assertTrue(String.valueOf(thrown.getMessage()).contains("versionRangeToString"),
                "消息必须点名成员，实际=" + thrown.getMessage());
    }
}
