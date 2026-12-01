package dev.unimute.convert.classification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 整合包清单读取：两种格式、两种「作废」、以及每一条降级都必须留下一行。
 *
 * <p>判据双向各有一条：该读的读出来了（家族、版本、逐件 sha1），该作废的整份作废（类型不对、路径越界）。
 * 只有一条的判据通常是从没触发过的那个方向。
 */
class ModpackManifestTest {

    private static Path write(Path directory, String name, String json) throws IOException {
        Files.createDirectories(directory);
        Path file = directory.resolve(name);
        Files.writeString(file, json, StandardCharsets.UTF_8);
        return directory;
    }

    @Test
    void absentManifestIsNotAFailureButStillLeavesALine(@TempDir Path directory) throws IOException {
        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(ModpackManifest.Kind.ABSENT, result.kind());
        assertFalse(result.contributesEvidence());
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_ABSENT")),
                "「没找」要留一行，否则与「没读」分不清：" + result.notes());
    }

    @Test
    void curseForgeManifestCarriesLoaderAndMinecraftVersion(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MANIFEST_JSON, """
                {
                  "manifestType": "minecraftModpack",
                  "manifestVersion": 1,
                  "name": "Create-Delight-Remake",
                  "minecraft": {
                    "version": "1.20.1",
                    "modLoaders": [ { "id": "forge-47.4.0", "primary": true } ]
                  },
                  "files": [
                    { "projectID": 419699, "fileID": 5137938,
                      "fileName": "architectury-9.2.14-forge.jar", "required": true }
                  ]
                }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(ModpackManifest.Kind.CURSEFORGE, result.kind());
        assertEquals("1.20.1", result.minecraftVersion().orElseThrow());
        assertEquals(List.of(new ModpackManifest.Loader("forge", "47.4.0", "forge-47.4.0")), result.loaders());
        assertEquals(1, result.files().size(), "记账一条被引用的项目");
        // CF 没有内容哈希：这一栏必须是空串，不许拿 fileName 凑一个。
        assertEquals("", result.files().get(0).sha1(), "CurseForge 清单没有内容哈希");
        assertEquals("", result.files().get(0).path(), "CurseForge 清单给不出可用的文件路径");
    }

    @Test
    void aForeignManifestJsonIsVoidedInsteadOfBeingRead(@TempDir Path directory) throws IOException {
        // 本机十几个 Edge 组件都有叫 manifest.json 的文件：不看类型就读会把别人的清单当我们自己的。
        write(directory, ModpackManifest.MANIFEST_JSON, """
                { "manifestType": "sidecar-update", "minecraft": { "version": "999" } }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(ModpackManifest.Kind.FOREIGN, result.kind());
        assertTrue(result.minecraftVersion().isEmpty(), "整份作废时不许带出任何结论");
        assertTrue(result.loaders().isEmpty(), "整份作废时不许带出任何结论");
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_FOREIGN")),
                result.notes().toString());
    }

    @Test
    void twoPrimaryLoaderFamiliesGiveNoEvidence(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MANIFEST_JSON, """
                {
                  "manifestType": "minecraftModpack",
                  "minecraft": {
                    "version": "1.20.1",
                    "modLoaders": [
                      { "id": "forge-47.4.0", "primary": true },
                      { "id": "fabric-0.15.11", "primary": true }
                    ]
                  }
                }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(ModpackManifest.Kind.CURSEFORGE, result.kind(), "类型是对的，整份不作废");
        assertTrue(result.loaders().isEmpty(), "分属多个 primary 家族时不替它们排序：" + result.loaders());
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_LOADER_CONFLICT")),
                result.notes().toString());
    }

    @Test
    void unrecognizedLoaderPrefixIsSkippedLineByLine(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MANIFEST_JSON, """
                {
                  "manifestType": "minecraftModpack",
                  "minecraft": {
                    "version": "1.20.1",
                    "modLoaders": [ { "id": "liteloader-1.12", "primary": true } ]
                  }
                }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertTrue(result.loaders().isEmpty(), "认不出的前缀不进加载器结论");
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_LOADER_UNRECOGNIZED id=liteloader-1.12")),
                result.notes().toString());
    }

    @Test
    void mrpackCarriesPerFileSha1AndLoaderFamily(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MRPACK_INDEX, """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "versionId": "1.0.0",
                  "files": [
                    {
                      "path": "mods/example.jar",
                      "hashes": { "sha1": "cc297357ff0031f805a744ca3a1378a112c2ddf4",
                                  "sha512": "d0760a2df6f123fb3546080a85f3a44608e1f8ad9f9f7c57b5380cf72235ad38" },
                      "env": { "client": "required", "server": "unsupported" }
                    }
                  ],
                  "dependencies": { "minecraft": "1.20.1", "fabric-loader": "0.15.11" }
                }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(ModpackManifest.Kind.MRPACK, result.kind());
        assertEquals("1.20.1", result.minecraftVersion().orElseThrow());
        assertEquals(List.of(new ModpackManifest.Loader("fabric", "0.15.11", "fabric-loader-0.15.11")), result.loaders());
        ModpackManifest.FileEntry file = result.files().get(0);
        assertEquals("mods/example.jar", file.path());
        assertEquals("cc297357ff0031f805a744ca3a1378a112c2ddf4", file.sha1(), "sha1 是接社区反查的入口");
        assertTrue(file.client(), "env.client=required");
        assertFalse(file.server(), "env.server=unsupported");
    }

    @Test
    void unknownFormatVersionIsNotInterpreted(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MRPACK_INDEX, """
                { "formatVersion": 2, "game": "minecraft", "dependencies": { "minecraft": "1.21.1" } }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(ModpackManifest.Kind.FORMAT_UNSUPPORTED, result.kind());
        assertTrue(result.minecraftVersion().isEmpty(), "不解释未来格式，也就不许从它身上读出结论");
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_FORMAT_UNSUPPORTED")),
                result.notes().toString());
    }

    @Test
    void unsafePathVoidsTheWholeManifestInsteadOfDroppingOneItem(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MRPACK_INDEX, """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "files": [
                    { "path": "mods/ok.jar", "hashes": { "sha1": "cc297357ff0031f805a744ca3a1378a112c2ddf4" } },
                    { "path": "../../windows/system32/evil.dll", "hashes": { "sha1": "aa" } }
                  ],
                  "dependencies": { "minecraft": "1.20.1", "fabric-loader": "0.15.11" }
                }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertTrue(result.files().isEmpty(), "路径越界时整份作废，不挑着读");
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_PATH_UNSAFE index=1")),
                result.notes().toString());
    }

    @Test
    void missingSha1KeepsTheItemAndSaysSo(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MRPACK_INDEX, """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "files": [
                    { "path": "mods/only-sha512.jar", "hashes": { "sha512": "d0760a2df6f1" } }
                  ],
                  "dependencies": { "minecraft": "1.20.1", "fabric-loader": "0.15.11" }
                }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(1, result.files().size(), "缺 sha1 只影响反查，不许把这一项丢掉");
        assertEquals("", result.files().get(0).sha1());
        assertEquals("d0760a2df6f1", result.files().get(0).sha512(), "不许拿别的算法凑 sha1");
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_HASH_ABSENT index=0")),
                result.notes().toString());
    }

    @Test
    void unknownDependencyKeyIsIgnoredWithALine(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MRPACK_INDEX, """
                {
                  "formatVersion": 1,
                  "game": "minecraft",
                  "dependencies": { "minecraft": "1.20.1", "forge": "47.4.0", "future-loader": "9.9" }
                }
                """);

        ModpackManifest.Result result = ModpackManifest.read(directory);

        assertEquals(List.of(new ModpackManifest.Loader("forge", "47.4.0", "forge-47.4.0")), result.loaders(),
                "认得出的照常给，认不出的不许让它顶掉");
        assertTrue(
                result.notes().stream().anyMatch(note -> note.startsWith("MANIFEST_DEPENDENCY_UNKNOWN key=future-loader")),
                result.notes().toString());
    }

    @Test
    void brokenJsonIsUnreadableNotAbsent(@TempDir Path directory) throws IOException {
        write(directory, ModpackManifest.MANIFEST_JSON, "{ this is not json");

        // 「文件不在」是 Kind.ABSENT（查得到的事实），「文件在但读不了」是我们自己的读取失败——
        // 后者抛出，由调用方决定拒绝还是记缺口，不许在这一层折成「没有这份清单」。
        IOException unreadable = assertThrows(IOException.class, () -> ModpackManifest.read(directory));

        assertTrue(unreadable.getMessage().contains("manifest.json"), unreadable.getMessage());
        assertTrue(unreadable.getMessage().contains("CURSEFORGE"), "抛出的异常必须说清读的是哪一种清单："
                + unreadable.getMessage());
        assertTrue(unreadable.getCause() != null, "原始读取异常必须作为 cause 带上，不许只剩一句人话");
    }
}
