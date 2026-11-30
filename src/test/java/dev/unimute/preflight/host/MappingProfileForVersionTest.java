package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 按版本取档案：查得到就给，查不到就空——**绝不兜底成 1.20.1**。
 *
 * <p>兜底的后果不是「多给了一份」，而是「一套命名空间套在别的版本的符号上」，而且日志里看不出是猜的。
 * 两条用例一起才有意义：一条证明该给的给了，一条证明不该给的空着。
 */
class MappingProfileForVersionTest {

    @Test
    void knownVersionReturnsItsProfile() {
        MappingProfile profile = MappingProfile.forVersion("1.20.1")
                .orElseThrow(() -> new AssertionError("1.20.1 是我们真有档案的版本，必须取得到"));

        assertEquals("1.20.1", profile.minecraftVersion());
        assertEquals(HostMemberProjection.INTERMEDIARY, profile.runtimeNamespace());
    }

    @Test
    void unknownVersionReturnsEmptyInsteadOfFallingBack() {
        assertFalse(
                MappingProfile.forVersion("1.21.1").isPresent(),
                "1.21.x 还没有档案：这里必须空着，兜底成 1.20.1 就是「猜一份」");
        assertFalse(
                MappingProfile.forVersion("26.1").isPresent(),
                "26 之后不做实现：声明里列了它，不代表我们有它的档案");
    }

    @Test
    void supportedSetSaysExactlyWhatWeHave() {
        assertEquals(Set.of("1.20.1"), MappingProfile.supportedVersions());
        assertTrue(MappingProfile.supportedVersions().contains("1.20.1"));
    }
}
