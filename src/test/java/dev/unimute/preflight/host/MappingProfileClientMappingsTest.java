package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code clientMappings} 的两档：{@code present} 与 {@code absent}。
 *
 * <p>{@code absent} 不是「表丢了」，是<b>本该没有</b>（去混淆版本上游不再发布 {@code client_mappings}）。
 * 把它读成缺失，就会把一个正常的版本报成环境缺陷；所以两档各自都要有正反用例——
 * 只判一个方向的判据，通常是那个从没触发过的方向。
 */
final class MappingProfileClientMappingsTest {

    @Test
    void absentWithRequiredRemapIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> build(MappingProfile.RuntimeRemap.REQUIRED, MappingProfile.ClientMappings.ABSENT, Map.of()));

        assertTrue(thrown.getMessage().contains("不该要求重映射"), thrown.getMessage());
    }

    @Test
    void presentWithIdentityRemapIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> build(MappingProfile.RuntimeRemap.IDENTITY, MappingProfile.ClientMappings.PRESENT, Map.of()));

        assertTrue(thrown.getMessage().contains("表在就必须用它"), thrown.getMessage());
    }

    @Test
    void absentCarryingMappingTablesIsRejected() {
        Map<String, MappingProfile.MappingSource> sources = new LinkedHashMap<>();
        sources.put("official->mojmap", new MappingProfile.MappingSource("proguard", "maps/x.txt"));

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> build(
                        MappingProfile.RuntimeRemap.IDENTITY, MappingProfile.ClientMappings.ABSENT, sources));

        assertTrue(thrown.getMessage().contains("映射表"), thrown.getMessage());
    }

    @Test
    void absentProfileIsAcceptedAndForbidsProjection() {
        MappingProfile profile =
                build(MappingProfile.RuntimeRemap.IDENTITY, MappingProfile.ClientMappings.ABSENT, Map.of());

        assertEquals(MappingProfile.ClientMappings.ABSENT, profile.clientMappings());
        assertTrue(profile.sources().isEmpty());

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class, profile::assertProjectionAllowed);
        assertTrue(thrown.getMessage().contains("clientMappings=absent"), thrown.getMessage());
    }

    @Test
    void profileJsonWithoutClientMappingsIsRejected(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("26.1.json");
        Files.writeString(file, """
                {
                  "profile": "26.1",
                  "minecraftVersion": "26.1",
                  "artifactNamespaces": { "forge": "mojmap" },
                  "runtimeNamespace": "mojmap",
                  "runtimeRemap": "identity",
                  "sources": {},
                  "identityAliases": ["mojmap"],
                  "namespaceTiers": ["format"],
                  "loaderVersionLines": [
                    { "loader": "minecraft", "identityKey": "minecraft", "knownLines": [] }
                  ],
                  "formats": {
                    "forge": {
                      "descriptorEntries": ["META-INF/mods.toml"],
                      "apiPackages": [],
                      "apiAnnotations": []
                    }
                  }
                }
                """);

        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, () -> MappingProfile.load(file));

        assertTrue(thrown.getMessage().contains("clientMappings"), thrown.getMessage());
    }

    @Test
    void jsonForAnUnmappedVersionLoadsAndAnswersItsVersion(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("26.1.json");
        Files.writeString(file, """
                {
                  "profile": "26.1",
                  "minecraftVersion": "26.1",
                  "artifactNamespaces": { "forge": "mojmap" },
                  "runtimeNamespace": "mojmap",
                  "runtimeRemap": "identity",
                  "clientMappings": "absent",
                  "sources": {},
                  "identityAliases": ["mojmap"],
                  "namespaceTiers": ["format"],
                  "loaderVersionLines": [
                    { "loader": "minecraft", "identityKey": "minecraft",
                      "knownLines": [
                        { "line": "26.1", "minecraftVersion": "26.1" },
                        { "line": "47.1", "minecraftVersion": "1.20.1" }
                      ] }
                  ],
                  "formats": {
                    "forge": {
                      "descriptorEntries": ["META-INF/mods.toml"],
                      "apiPackages": [],
                      "apiAnnotations": []
                    }
                  }
                }
                """);

        MappingProfile profile = MappingProfile.load(file);

        assertEquals("26.1", profile.minecraftVersion());
        assertEquals(MappingProfile.ClientMappings.ABSENT, profile.clientMappings());
        assertEquals(MappingProfile.RuntimeRemap.IDENTITY, profile.runtimeRemap());
        assertTrue(profile.sources().isEmpty(), "absent 的档案不该带任何映射表");
    }

    private static MappingProfile build(
            MappingProfile.RuntimeRemap remap,
            MappingProfile.ClientMappings clientMappings,
            Map<String, MappingProfile.MappingSource> sources) {
        Map<String, String> namespaces = new LinkedHashMap<>();
        namespaces.put("forge", HostMemberProjection.MOJMAP);
        Map<String, MappingProfile.ArtifactFormat> formats = new LinkedHashMap<>();
        formats.put(
                "forge",
                new MappingProfile.ArtifactFormat(
                        "forge", Set.of("META-INF/mods.toml"), Set.of("net/minecraftforge/"), Set.of()));
        return new MappingProfile(
                "26.1",
                "26.1",
                namespaces,
                HostMemberProjection.MOJMAP,
                remap,
                clientMappings,
                sources,
                Set.of("mojmap"),
                List.of(MappingProfile.TIER_FORMAT),
                List.of(),
                formats);
    }
}
