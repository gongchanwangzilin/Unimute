package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * 版本档案：格式 → 命名空间的映射、版本线的契约键、以及「哪些槽位空着」的自证。
 *
 * <p>判据是「加第二个版本要不要改转换层的形状」。1.20.1 的档案必须自己能回答「这个格式的制品用哪套名字」与
 * 「加载器版本取契约哪一条」，否则消费方只能按格式写 if 去挑、按版本写死号——那正是这条判据要否掉的东西。
 */
class MappingProfileTest {

    @Test
    void artifactNamespaceIsPerFormatNotOneString() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals(HostMemberProjection.MOJMAP, profile.artifactNamespace("forge"));
        assertEquals(HostMemberProjection.MOJMAP, profile.artifactNamespace("neoforge"));
        assertEquals(HostMemberProjection.INTERMEDIARY, profile.artifactNamespace("fabric"));
        assertEquals(
                Set.of("fabric", "forge", "neoforge"), profile.artifactNamespaces().keySet());
        assertThrows(
                IllegalArgumentException.class,
                () -> profile.artifactNamespace("liteloader"),
                "不认识的格式要抛，不许返回空让调用方猜");
    }

    @Test
    void versionLinesAreContractKeysNotNumbers() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals("forge", profile.contractKey("forge").orElseThrow());
        assertEquals("fabricloader", profile.contractKey("fabricloader").orElseThrow());
        assertEquals(
                Set.of("fabric", "fabricloader", "forge", "minecraft", "neoforge"),
                profile.contractKeys());
        for (MappingProfile.LoaderVersionLine line : profile.loaderVersionLines()) {
            boolean hasDigit = line.identityKey().chars().anyMatch(Character::isDigit);
            assertTrue(!hasDigit, "版本线这一格不许存号，存的是契约表的键: " + line);
        }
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
        assertEquals(
                List.of(MappingProfile.TIER_ARTIFACT_REFMAP, MappingProfile.TIER_FORMAT),
                profile.namespaceTiers());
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
                List.of("artifactNamespaces", "formats", "loaderVersionLines", "sources"), placeholder.emptySlots());
    }

    @Test
    void formatWithoutANamespaceIsRejectedAtConstruction() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "1.20.1",
                        "1.20.1",
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        HostMemberProjection.INTERMEDIARY,
                        MappingProfile.RuntimeRemap.REQUIRED,
                        Map.of(
                                "official->intermediary",
                                new MappingProfile.MappingSource("tiny-v2", "mappings.tiny"),
                                "official->mojmap",
                                new MappingProfile.MappingSource("proguard", "client.txt")),
                        Set.of("mojmap"),
                        List.of(MappingProfile.TIER_FORMAT),
                        List.of(new MappingProfile.LoaderVersionLine("minecraft", "minecraft")),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge", Set.of("META-INF/mods.toml"), Set.of("net/minecraftforge/")),
                                "fabric",
                                new MappingProfile.ArtifactFormat(
                                        "fabric", Set.of("fabric.mod.json"), Set.of("net/fabricmc/")))));
        assertTrue(thrown.getMessage().contains("键集必须一致"), thrown.getMessage());
    }

    @Test
    void namespaceWithoutATableToReachItIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "1.20.1",
                        "1.20.1",
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        HostMemberProjection.INTERMEDIARY,
                        MappingProfile.RuntimeRemap.REQUIRED,
                        Map.of(
                                "official->intermediary",
                                new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        Set.of("mojmap"),
                        List.of(MappingProfile.TIER_FORMAT),
                        List.of(new MappingProfile.LoaderVersionLine("minecraft", "minecraft")),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge", Set.of("META-INF/mods.toml"), Set.of("net/minecraftforge/")))));
        assertTrue(thrown.getMessage().contains("mojmap"), thrown.getMessage());
    }

    @Test
    void twoVersionLinesForTheSameLoaderAreRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "1.20.1",
                        "1.20.1",
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        HostMemberProjection.INTERMEDIARY,
                        MappingProfile.RuntimeRemap.REQUIRED,
                        Map.of(
                                "official->intermediary",
                                new MappingProfile.MappingSource("tiny-v2", "mappings.tiny"),
                                "official->mojmap",
                                new MappingProfile.MappingSource("proguard", "client.txt")),
                        Set.of("mojmap"),
                        List.of(MappingProfile.TIER_FORMAT),
                        List.of(
                                new MappingProfile.LoaderVersionLine("forge", "forge"),
                                new MappingProfile.LoaderVersionLine("forge", "neoforge"),
                                new MappingProfile.LoaderVersionLine("minecraft", "minecraft")),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge", Set.of("META-INF/mods.toml"), Set.of("net/minecraftforge/")))));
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
                        MappingProfile.RuntimeRemap.DISABLED,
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
                    { "loader": "fabric", "identityKey": "fabric" },
                    { "loader": "fabricloader", "identityKey": "fabricloader" },
                    { "loader": "forge", "identityKey": "forge" },
                    { "loader": "minecraft", "identityKey": "minecraft" },
                    { "loader": "neoforge", "identityKey": "neoforge" }
                  ],
                  "formats": {
                    "fabric": {
                      "descriptorEntries": ["fabric.mod.json"],
                      "apiPackages": ["net/fabricmc/"]
                    },
                    "forge": {
                      "descriptorEntries": ["META-INF/mods.toml"],
                      "apiPackages": ["net/minecraftforge/"]
                    },
                    "neoforge": {
                      "descriptorEntries": ["META-INF/neoforge.mods.toml"],
                      "apiPackages": ["net/neoforged/", "net/minecraftforge/"]
                    }
                  }
                }
                """, StandardCharsets.UTF_8);

        assertEquals(MappingProfile.minecraft1201(), MappingProfile.load(file));
    }

    @Test
    void sourceDirectionWithoutTheArrowIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "1.20.1",
                        "1.20.1",
                        Map.of("forge", HostMemberProjection.MOJMAP),
                        HostMemberProjection.INTERMEDIARY,
                        MappingProfile.RuntimeRemap.REQUIRED,
                        Map.of("intermediary", new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        Set.of("mojmap"),
                        List.of(MappingProfile.TIER_FORMAT),
                        List.of(new MappingProfile.LoaderVersionLine("minecraft", "minecraft")),
                        Map.of(
                                "forge",
                                new MappingProfile.ArtifactFormat(
                                        "forge",
                                        Set.of("META-INF/mods.toml"),
                                        Set.of("net/minecraftforge/")))));
        assertTrue(thrown.getMessage().contains("->"), thrown.getMessage());
    }
    @Test
    void unknownHeadKeyStopsTheLoadAndNamesItself(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("extra.json");
        Files.writeString(file, """
                {
                  "profile": "1.20.1",
                  "minecraftVersion": "1.20.1",
                  "artifactNamespaces": {},
                  "runtimeNamespace": "intermediary",
                  "runtimeRemap": "required",
                  "sources": {},
                  "identityAliases": ["mojmap"],
                  "namespaceTiers": ["format"],
                  "loaderVersionLines": [],
                  "formats": {},
                  "mixinPriority": 1000
                }
                """, StandardCharsets.UTF_8);

        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, () -> MappingProfile.load(file));
        assertTrue(thrown.getMessage().contains("mixinPriority"), thrown.getMessage());
    }

    @Test
    void remapModeIsReadLiterallyAndRebadgedWhenItIsNotOneOfTheTwoWords(@TempDir Path directory)
            throws IOException {
        Path file = directory.resolve("half.json");
        Files.writeString(file, """
                {
                  "profile": "26.x",
                  "minecraftVersion": "26.1",
                  "artifactNamespaces": {},
                  "runtimeNamespace": "mojmap",
                  "runtimeRemap": "sometimes",
                  "sources": {},
                  "identityAliases": ["mojmap"],
                  "namespaceTiers": ["format"],
                  "loaderVersionLines": [],
                  "formats": {}
                }
                """, StandardCharsets.UTF_8);

        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, () -> MappingProfile.load(file));
        assertTrue(thrown.getMessage().contains("sometimes"), thrown.getMessage());
    }
}
