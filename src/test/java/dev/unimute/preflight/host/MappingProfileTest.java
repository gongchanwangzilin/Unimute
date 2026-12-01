package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 版本档案：格式 → 命名空间、版本线的契约键与「编号 → MC 版本」表、加载器注解内部名、哪些槽位空着。
 *
 * <p>判据是「加第二个版本要不要改转换层的形状」。加版本时换的是**数据**：格式的命名空间、描述符条目名、
 * 注解内部名、编号→MC 的对应表。任何一格缺失都会让消费方去猜，所以每格要么被填、要么被 {@code emptySlots()} 点名。
 */
class MappingProfileTest {

    private static MappingProfile profile(
            Map<String, String> artifactNamespaces,
            Map<String, MappingProfile.ArtifactFormat> formats,
            Map<String, MappingProfile.MappingSource> sources,
            List<MappingProfile.LoaderVersionLine> lines) {
        return new MappingProfile(
                "1.20.1",
                "1.20.1",
                artifactNamespaces,
                HostMemberProjection.INTERMEDIARY,
                MappingProfile.RuntimeRemap.REQUIRED,
                MappingProfile.ClientMappings.PRESENT,
                sources,
                Set.of("mojmap"),
                List.of(MappingProfile.TIER_FORMAT),
                lines,
                formats);
    }

    private static Map<String, MappingProfile.MappingSource> bothTables() {
        return Map.of(
                "official->intermediary", new MappingProfile.MappingSource("tiny-v2", "mappings.tiny"),
                "official->mojmap", new MappingProfile.MappingSource("proguard", "client.txt"));
    }

    @Test
    void artifactNamespaceIsPerFormatNotOneString() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals(HostMemberProjection.MOJMAP, profile.artifactNamespaces().get("forge"));
        assertEquals(HostMemberProjection.MOJMAP, profile.artifactNamespaces().get("neoforge"));
        assertEquals(HostMemberProjection.INTERMEDIARY, profile.artifactNamespaces().get("fabric"));
        assertEquals(Set.of("fabric", "forge", "neoforge"), profile.artifactNamespaces().keySet());
        // 没有槽位就是没有槽位：`artifactNamespace(String)` 那个「不认识就抛」的守卫随方法一起删了，
        // 它问的和这个组件是同一个问题。**这里是缺席断言，不是「不许返回空」的守卫**——哪天真有产品侧
        // 读这个组件去猜命名空间，守卫要加在**那个读取点**上，不许再长出第二个能答同一问题的入口。
        assertFalse(
                profile.artifactNamespaces().containsKey("liteloader"),
                "档案里没有这个格式的槽位；读出来是缺席，不是默认值");
    }

    @Test
    void versionLinesAreContractKeysAndCarryTheNumberToMinecraftTable() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals("forge", profile.contractKey("forge").orElseThrow());
        assertEquals(
                Set.of("fabric", "fabricloader", "forge", "minecraft", "neoforge"),
                profile.contractKeys());
        for (MappingProfile.LoaderVersionLine line : profile.loaderVersionLines()) {
            boolean hasDigit = line.identityKey().chars().anyMatch(Character::isDigit);
            assertTrue(!hasDigit, "版本线这一格不许存号，存的是契约表的键: " + line);
        }
        assertEquals(
                List.of(
                        new MappingProfile.VersionLine("43.0", "1.19.2"),
                        new MappingProfile.VersionLine("44.0", "1.19.3"),
                        new MappingProfile.VersionLine("45.0", "1.19.4"),
                        new MappingProfile.VersionLine("46.0", "1.20"),
                        new MappingProfile.VersionLine("47.1", "1.20.1")),
                profile.knownLines("forge"));
        assertEquals(
                List.of(), profile.knownLines("fabricloader"), "fabric-loader 的编号不编码 MC 版本，显式空");
        assertThrows(IllegalArgumentException.class, () -> profile.knownLines("liteloader"));
    }

    @Test
    void loaderAnnotationNamesAreNotTheFormatPackagePrefixes() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals(
                Set.of(
                        "Lnet/minecraftforge/fml/common/Mod;",
                        "Lnet/minecraftforge/eventbus/api/SubscribeEvent;"),
                profile.formats().get("forge").apiAnnotations());
        assertEquals(Set.of("net/minecraftforge/"), profile.formats().get("forge").apiPackages());
        assertEquals(
                Set.of(),
                profile.formats().get("fabric").apiAnnotations(),
                "Fabric 的入口点写在 fabric.mod.json，没有加载器注解——这一格是显式空");
    }

    @Test
    void everyContractKeyExistsInTheContractVersionTable() throws IOException {
        JsonNode contract =
                new ObjectMapper().readTree(Files.readString(Path.of("contracts", "version-identity.json")));
        Set<String> known = new LinkedHashSet<>();
        for (JsonNode identity : contract.get("identities")) {
            known.add(identity.get("id").asText());
        }

        assertTrue(!known.isEmpty(), "契约版本表读到 0 条身份，这条判据等于没跑");
        for (String key : MappingProfile.minecraft1201().contractKeys()) {
            assertTrue(known.contains(key), "契约版本表里没有身份「" + key + "」，消费方会读到空: " + known);
        }
    }

    @Test
    void realProfileIsFilledAndTheProjectionGatePasses() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals(MappingProfile.RuntimeRemap.REQUIRED, profile.runtimeRemap());
        assertEquals(
                "maps/intermediary/mappings/mappings.tiny",
                profile.source("official", "intermediary")
                        .map(MappingProfile.MappingSource::path)
                        .orElseThrow(() -> new AssertionError("缺少 official->intermediary 这张表")));
        assertEquals("proguard", profile.source("official", "mojmap").orElseThrow().kind());
        assertEquals(List.of(), profile.emptySlots(), "真实档案不许有空槽位");
        profile.assertProjectionAllowed();
    }

    @Test
    void placeholderRefusesToBuildAProjectionAndNamesWhatItHasNotFilled() {
        MappingProfile placeholder = MappingProfile.deobfuscatedPlaceholder("26.x", "26.1");

        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, placeholder::assertProjectionAllowed);
        assertTrue(thrown.getMessage().contains("disabled"), "报文要点名是哪一档: " + thrown.getMessage());
        assertEquals(
                List.of("artifactNamespaces", "formats", "loaderVersionLines", "sources"),
                placeholder.emptySlots());
    }
    @Test
    void formatWithoutANamespaceIsRejectedAtConstruction() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> profile(
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge",
                                        Set.of("META-INF/mods.toml"),
                                        Set.of("net/minecraftforge/"),
                                        Set.of()),
                                "fabric",
                                new MappingProfile.ArtifactFormat(
                                        "fabric",
                                        Set.of("fabric.mod.json"),
                                        Set.of("net/fabricmc/"),
                                        Set.of())),
                        bothTables(),
                        List.of(new MappingProfile.LoaderVersionLine("minecraft", "minecraft", List.of()))));
        assertTrue(thrown.getMessage().contains("键集必须一致"), thrown.getMessage());
    }

    @Test
    void namespaceWithoutATableToReachItIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> profile(
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge",
                                        Set.of("META-INF/mods.toml"),
                                        Set.of("net/minecraftforge/"),
                                        Set.of())),
                        Map.of(
                                "official->intermediary",
                                new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        List.of(new MappingProfile.LoaderVersionLine("minecraft", "minecraft", List.of()))));
        assertTrue(thrown.getMessage().contains("mojmap"), thrown.getMessage());
    }
    @Test
    void numberTableThatNeverLandsOnThisProfilesMinecraftVersionIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> profile(
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge",
                                        Set.of("META-INF/mods.toml"),
                                        Set.of("net/minecraftforge/"),
                                        Set.of())),
                        bothTables(),
                        List.of(
                                new MappingProfile.LoaderVersionLine(
                                        "forge",
                                        "forge",
                                        List.of(new MappingProfile.VersionLine("21.1", "1.21.1"))),
                                new MappingProfile.LoaderVersionLine("minecraft", "minecraft", List.of()))));
        assertTrue(thrown.getMessage().contains("没有一条落在"), thrown.getMessage());
    }

    @Test
    void twoVersionLinesForTheSameLoaderAreRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> profile(
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge",
                                        Set.of("META-INF/mods.toml"),
                                        Set.of("net/minecraftforge/"),
                                        Set.of())),
                        bothTables(),
                        List.of(
                                new MappingProfile.LoaderVersionLine("forge", "forge", List.of()),
                                new MappingProfile.LoaderVersionLine("forge", "neoforge", List.of()),
                                new MappingProfile.LoaderVersionLine("minecraft", "minecraft", List.of()))));
        assertTrue(thrown.getMessage().contains("出现两次"), thrown.getMessage());
    }
    @Test
    void disabledProfileCarryingMappingTablesIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "26.x",
                        "26.1",
                        Map.of(),
                        HostMemberProjection.MOJMAP,
                        MappingProfile.RuntimeRemap.IDENTITY,
                        MappingProfile.ClientMappings.ABSENT,
                        Map.of(
                                "official->intermediary",
                                new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        Set.of("mojmap"),
                        List.of(MappingProfile.TIER_FORMAT),
                        List.of(),
                        Map.of()));
        assertTrue(thrown.getMessage().contains("映射表"), thrown.getMessage());
    }

    @Test
    void sourceDirectionWithoutTheArrowIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> profile(
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge",
                                        Set.of("META-INF/mods.toml"),
                                        Set.of("net/minecraftforge/"),
                                        Set.of())),
                        Map.of("intermediary", new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        List.of(new MappingProfile.LoaderVersionLine("minecraft", "minecraft", List.of()))));
        assertTrue(thrown.getMessage().contains("->"), thrown.getMessage());
    }
    @Test
    void profileJsonLoadsIntoTheSameProfileTheFactoryBuilds(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("1.20.1.json");
        Files.writeString(file, """
                {
                  "profile": "1.20.1",
                  "minecraftVersion": "1.20.1",
                  "artifactNamespaces": {
                    "fabric": "intermediary",
                    "forge": "mojmap",
                    "neoforge": "mojmap"
                  },
                  "runtimeNamespace": "intermediary",
                  "runtimeRemap": "required",
                  "clientMappings": "present",
                  "sources": {
                    "official->intermediary": {
                      "kind": "tiny-v2",
                      "path": "maps/intermediary/mappings/mappings.tiny"
                    },
                    "official->mojmap": {
                      "kind": "proguard",
                      "path": "maps/client-mappings-1.20.1.txt"
                    }
                  },
                  "identityAliases": ["mojmap"],
                  "namespaceTiers": ["artifact-refmap", "format"],
                  "loaderVersionLines": [
                    { "loader": "fabric", "identityKey": "fabric", "knownLines": [] },
                    { "loader": "fabricloader", "identityKey": "fabricloader", "knownLines": [] },
                    { "loader": "forge", "identityKey": "forge", "knownLines": [
                        { "line": "43.0", "minecraftVersion": "1.19.2" },
                        { "line": "44.0", "minecraftVersion": "1.19.3" },
                        { "line": "45.0", "minecraftVersion": "1.19.4" },
                        { "line": "46.0", "minecraftVersion": "1.20" },
                        { "line": "47.1", "minecraftVersion": "1.20.1" } ] },
                    { "loader": "minecraft", "identityKey": "minecraft",
                      "knownLines": [ { "line": "1.20.1", "minecraftVersion": "1.20.1" } ] },
                    { "loader": "neoforge", "identityKey": "neoforge", "knownLines": [
                        { "line": "20.2", "minecraftVersion": "1.20.2" },
                        { "line": "20.4", "minecraftVersion": "1.20.4" },
                        { "line": "20.6", "minecraftVersion": "1.20.6" },
                        { "line": "21.0", "minecraftVersion": "1.21" },
                        { "line": "21.1", "minecraftVersion": "1.21.1" },
                        { "line": "47.1", "minecraftVersion": "1.20.1" } ] }
                  ],
                  "formats": {
                    "fabric": {
                      "descriptorEntries": ["fabric.mod.json"],
                      "apiPackages": ["net/fabricmc/"],
                      "apiAnnotations": []
                    },
                    "forge": {
                      "descriptorEntries": ["META-INF/mods.toml"],
                      "apiPackages": ["net/minecraftforge/"],
                      "apiAnnotations": [
                        "Lnet/minecraftforge/fml/common/Mod;",
                        "Lnet/minecraftforge/eventbus/api/SubscribeEvent;"
                      ]
                    },
                    "neoforge": {
                      "descriptorEntries": ["META-INF/neoforge.mods.toml"],
                      "apiPackages": ["net/neoforged/", "net/minecraftforge/"],
                      "apiAnnotations": [
                        "Lnet/minecraftforge/fml/common/Mod;",
                        "Lnet/minecraftforge/eventbus/api/SubscribeEvent;"
                      ]
                    }
                  }
                }
                """, StandardCharsets.UTF_8);

        assertEquals(MappingProfile.minecraft1201(), MappingProfile.load(file));
    }
}
