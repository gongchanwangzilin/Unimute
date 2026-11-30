package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 去混淆档案（{@code runtimeRemap=disabled}）的两条判据，两个方向各一条。
 *
 * <p>为什么这组要单独存在：此前的校验只挂在 {@code REQUIRED} 那一侧，于是
 * 「没有映射表的档案」可以什么都不声明就构造成功——而空输入永远给出一个合法的结论。
 * 去混淆版本（26.1 起）恰恰是这种档案，它的版本线、身份行、编号表一样要能回答问题。
 */
final class MappingProfileUnmappedTest {

    @Test
    void unmappedProfileAnsweringItsOwnVersionIsAccepted() {
        MappingProfile profile = profile(
                List.of(line("minecraft", "minecraft", "26.1", "26.1")), Map.of());

        assertEquals("26.1", profile.minecraftVersion());
        assertEquals(MappingProfile.RuntimeRemap.IDENTITY, profile.runtimeRemap());
        assertTrue(profile.sources().isEmpty());
    }

    @Test
    void unmappedProfileWhoseVersionLineLandsOnAnotherMinecraftVersionIsRejected() {
        List<MappingProfile.LoaderVersionLine> lines = List.of(
                line("forge", "forge", "47.1", "1.20.1"),
                line("minecraft", "minecraft", "26.1", "26.1"));

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class, () -> profile(lines, Map.of()));

        assertTrue(thrown.getMessage().contains("1.20.1"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("26.1"), thrown.getMessage());
    }

    @Test
    void unmappedProfileWithoutMinecraftIdentityLineIsRejected() {
        List<MappingProfile.LoaderVersionLine> lines = List.of(line("forge", "forge", "62.1", "26.1"));

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class, () -> profile(lines, Map.of()));

        assertTrue(thrown.getMessage().contains("minecraft"), thrown.getMessage());
    }

    @Test
    void unmappedProfileCarryingAMappingTableIsRejected() {
        Map<String, MappingProfile.MappingSource> sources = new LinkedHashMap<>();
        sources.put("official->mojmap", new MappingProfile.MappingSource("proguard", "maps/x.txt"));

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> profile(List.of(line("minecraft", "minecraft", "26.1", "26.1")), sources));

        assertTrue(thrown.getMessage().contains("映射表"), thrown.getMessage());
    }

    @Test
    void placeholderStaysConstructibleAndNamesWhatItStillLacks() {
        MappingProfile placeholder = MappingProfile.deobfuscatedPlaceholder("mc-26.1", "26.1");

        assertEquals("26.1", placeholder.minecraftVersion());
        assertEquals(
                List.of("artifactNamespaces", "formats", "loaderVersionLines", "sources"),
                placeholder.emptySlots());
    }

    private static MappingProfile profile(
            List<MappingProfile.LoaderVersionLine> lines,
            Map<String, MappingProfile.MappingSource> sources) {
        Map<String, String> namespaces = new LinkedHashMap<>();
        namespaces.put("forge", "mojmap");
        Map<String, MappingProfile.ArtifactFormat> formats = new LinkedHashMap<>();
        formats.put(
                "forge",
                new MappingProfile.ArtifactFormat(
                        "forge", Set.of("META-INF/mods.toml"), Set.of("net/minecraftforge/"), Set.of()));
        return new MappingProfile(
                "mc-26.1",
                "26.1",
                namespaces,
                "mojmap",
                MappingProfile.RuntimeRemap.IDENTITY,
                MappingProfile.ClientMappings.ABSENT,
                sources,
                Set.of("mojmap"),
                List.of(MappingProfile.TIER_FORMAT),
                lines,
                formats);
    }

    private static MappingProfile.LoaderVersionLine line(
            String loader, String identityKey, String versionLine, String minecraftVersion) {
        return new MappingProfile.LoaderVersionLine(
                loader, identityKey, List.of(new MappingProfile.VersionLine(versionLine, minecraftVersion)));
    }
}
