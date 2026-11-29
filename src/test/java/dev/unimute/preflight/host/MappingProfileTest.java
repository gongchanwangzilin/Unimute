package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 版本档案：两个槽位（加载器版本线、制品格式）与「哪些槽位空着」的自证。
 *
 * <p>判据是「加第二个版本要不要改转换层的形状」。1.20.1 的档案必须自己能回答「加载器落在哪条版本线上」
 * 与「认哪份描述符」，否则转换层只能按版本写 if——那正是这条判据要否掉的东西。
 * 去混淆期的占位档案反过来：它必须点名自己缺哪几格，不许把空表当成「这个版本没有这些形态」。
 */
class MappingProfileTest {

    @Test
    void realProfileCarriesBothDirectionsAndTheProjectionGatePasses() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals(MappingProfile.RuntimeRemap.REQUIRED, profile.runtimeRemap());
        assertEquals(
                "maps/intermediary/mappings/mappings.tiny",
                profile.source("official", "intermediary")
                        .map(MappingProfile.MappingSource::path)
                        .orElseThrow(() -> new AssertionError("缺少 official->intermediary 这张表")));
        assertEquals("proguard", profile.source("official", "mojmap").orElseThrow().kind());
        profile.assertProjectionAllowed();
    }

    @Test
    void realProfileAnswersWhichLoaderLineAndWhichDescriptorBelongToIt() {
        MappingProfile profile = MappingProfile.minecraft1201();

        assertEquals("47", profile.versionLine("forge").orElseThrow());
        assertEquals("0.15", profile.versionLine("fabricloader").orElseThrow());
        assertEquals(List.of("fabricloader", "forge", "neoforge"), profile.loaders());
        assertEquals(
                Set.of("META-INF/neoforge.mods.toml"),
                profile.formats().get("neoforge").descriptorEntries());
        assertEquals(List.of(), profile.emptySlots(), "真实档案不许有空槽位");
    }

    @Test
    void placeholderRefusesToBuildAProjection() {
        MappingProfile placeholder = MappingProfile.deobfuscatedPlaceholder("26.x", "26.1");

        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, placeholder::assertProjectionAllowed);
        assertTrue(thrown.getMessage().contains("disabled"), "报文要点名是哪一档: " + thrown.getMessage());
    }

    @Test
    void placeholderNamesTheSlotsItHasNotFilled() {
        MappingProfile placeholder = MappingProfile.deobfuscatedPlaceholder("26.x", "26.1");

        assertEquals(List.of("formats", "loaderVersionLines", "sources"), placeholder.emptySlots());
    }

    @Test
    void realProfileWithoutFormatsIsRejectedInsteadOfBeingTreatedAsNoFormats() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "1.20.1",
                        "1.20.1",
                        HostMemberProjection.MOJMAP,
                        HostMemberProjection.INTERMEDIARY,
                        MappingProfile.RuntimeRemap.REQUIRED,
                        Map.of(
                                "official->intermediary",
                                new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        Set.of("mojmap"),
                        List.of(new MappingProfile.LoaderVersionLine("forge", "47")),
                        Map.of()));
        assertTrue(thrown.getMessage().contains("制品格式"), thrown.getMessage());
    }

    @Test
    void profileJsonLoadsIntoTheSameProfileTheFactoryBuilds(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("1.20.1.json");
        Files.writeString(file, """
                {
                  "profile": "1.20.1",
                  "minecraftVersion": "1.20.1",
                  "artifactNamespace": "mojmap",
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
                  "loaderVersionLines": [
                    { "loader": "forge", "versionLine": "47" },
                    { "loader": "neoforge", "versionLine": "47" },
                    { "loader": "fabricloader", "versionLine": "0.15" }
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
    void unknownHeadKeyStopsTheLoadAndNamesItself(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("extra.json");
        Files.writeString(file, """
                {
                  "profile": "1.20.1",
                  "minecraftVersion": "1.20.1",
                  "artifactNamespace": "mojmap",
                  "runtimeNamespace": "intermediary",
                  "runtimeRemap": "required",
                  "sources": {},
                  "identityAliases": ["mojmap"],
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
                  "artifactNamespace": "mojmap",
                  "runtimeNamespace": "mojmap",
                  "runtimeRemap": "sometimes",
                  "sources": {},
                  "identityAliases": ["mojmap"],
                  "loaderVersionLines": [],
                  "formats": {}
                }
                """, StandardCharsets.UTF_8);

        IllegalArgumentException thrown =
                assertThrows(IllegalArgumentException.class, () -> MappingProfile.load(file));
        assertTrue(thrown.getMessage().contains("sometimes"), thrown.getMessage());
    }

    @Test
    void disabledProfileCarryingMappingTablesIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "26.x",
                        "26.1",
                        HostMemberProjection.MOJMAP,
                        HostMemberProjection.MOJMAP,
                        MappingProfile.RuntimeRemap.DISABLED,
                        Map.of(
                                "official->intermediary",
                                new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        Set.of("mojmap"),
                        List.of(),
                        Map.of()));
        assertTrue(thrown.getMessage().contains("映射表"), thrown.getMessage());
    }

    @Test
    void sourceDirectionWithoutTheArrowIsRejected() {
        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> new MappingProfile(
                        "1.20.1",
                        "1.20.1",
                        HostMemberProjection.MOJMAP,
                        HostMemberProjection.INTERMEDIARY,
                        MappingProfile.RuntimeRemap.REQUIRED,
                        Map.of("intermediary", new MappingProfile.MappingSource("tiny-v2", "mappings.tiny")),
                        Set.of("mojmap"),
                        List.of(new MappingProfile.LoaderVersionLine("forge", "47")),
                        Map.of(
                                "fabric",
                                new MappingProfile.ArtifactFormat(
                                        "fabric", Set.of("fabric.mod.json"), Set.of("net/fabricmc/")))));
        assertTrue(thrown.getMessage().contains("->"), thrown.getMessage());
    }
}
