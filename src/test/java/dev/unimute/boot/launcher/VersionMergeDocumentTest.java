package dev.unimute.boot.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 文档级合并（{@link VersionMerge#merge}）的判据，以及与既有 {@link VersionMerge#resolve} 的边界：
 *
 * <ul>
 *   <li>子覆盖父：{@code -Xmx2G} / {@code -Xmx4G} → 文档里只剩一条 {@code -Xmx4G}；</li>
 *   <li>{@code resolve} 的行为**一个字节都没变**：它仍把两边都留着（命令行语义），不许被这次重构带走；</li>
 *   <li>{@code -cp} 两边都丢弃；库按 {@code name} 去重、无 artifact 的丢弃；</li>
 *   <li>扰动用例：只改一个库的 artifact 路径 → 合并结果必须不同（防「合并其实是空的」）。</li>
 * </ul>
 */
class VersionMergeDocumentTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode parse(String text) throws Exception {
        return JSON.readTree(text);
    }

    private static JsonNode parent() throws Exception {
        return parse("""
                {
                  "id": "1.20.1",
                  "mainClass": "net.minecraft.client.main.Main",
                  "type": "release",
                  "assets": "5",
                  "assetIndex": { "id": "5" },
                  "javaVersion": { "component": "java-runtime-gamma", "majorVersion": 17 },
                  "libraries": [
                    { "name": "com.mojang:minecraft:1.20.1",
                      "downloads": { "artifact": { "path": "com/mojang/minecraft/1.20.1/minecraft-1.20.1.jar" } } },
                    { "name": "com.electronwill.night-config:core:3.6.4", "downloads": { "artifact": { "path": "a/core.jar" } } },
                    { "name": "com.example:BINPATCH:1@lzma" }
                  ],
                  "arguments": {
                    "jvm": [ "-Xmx2G", "-cp", "${classpath}", "-Dparent=1" ],
                    "game": [ "--username", "a", "--parentMarker" ]
                  }
                }
                """);
    }

    private static JsonNode child() throws Exception {
        return parse("""
                {
                  "id": "1.20.1-unimute",
                  "inheritsFrom": "1.20.1",
                  "mainClass": "dev.unimute.boot.UnimuteEntry",
                  "libraries": [
                    { "name": "com.electronwill.night-config:core:3.6.4", "downloads": { "artifact": { "path": "b/core.jar" } } },
                    { "name": "dev.unimute:unimute-boot:0.1.0",
                      "downloads": { "artifact": { "path": "dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar" } } }
                  ],
                  "arguments": { "jvm": [ "-Xmx4G" ], "game": [ "--username", "b" ] }
                }
                """);
    }

    private static List<String> texts(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(node -> values.add(node.asText()));
        return values;
    }

    @Test
    void childHeapFlagReplacesTheParentOneExactlyOnce() throws Exception {
        JsonNode merged = VersionMerge.merge(parent(), child());
        List<String> jvm = texts(merged.path("arguments").path("jvm"));

        assertEquals(1, jvm.stream().filter(value -> value.startsWith("-Xmx")).count(), jvm.toString());
        assertTrue(jvm.contains("-Xmx4G"), "子（4G）必须覆盖父（2G）：" + jvm);
        assertFalse(jvm.contains("-Xmx2G"), "父的 2G 不许留下来：" + jvm);
    }

    @Test
    void twoTokenOptionIsDeduplicatedByOptionName() throws Exception {
        JsonNode merged = VersionMerge.merge(parent(), child());
        List<String> game = texts(merged.path("arguments").path("game"));

        assertEquals(1, game.stream().filter(value -> value.equals("--username")).count(), game.toString());
        assertTrue(game.contains("b"), "用户名取子的值：" + game);
        assertFalse(game.contains("a"), "父的用户名不许留下来：" + game);
        assertTrue(game.contains("--parentMarker"), "父的其他参数必须保留：" + game);
    }

    @Test
    void classpathOptionsAreDroppedFromBothSides() throws Exception {
        JsonNode merged = VersionMerge.merge(parent(), child());
        List<String> jvm = texts(merged.path("arguments").path("jvm"));

        assertFalse(jvm.contains("-cp"), "合并文档里不许钉死类路径：" + jvm);
        assertFalse(jvm.contains("${classpath}"), "类路径占位符也不许进文档：" + jvm);
        assertTrue(jvm.contains("-Dparent=1"), "其余参数照旧保留：" + jvm);
    }

    @Test
    void librariesAreUnionedByNameWithChildWinning() throws Exception {
        JsonNode merged = VersionMerge.merge(parent(), child());
        List<String> names = new ArrayList<>();
        merged.path("libraries").forEach(library -> names.add(library.path("name").asText()));

        assertEquals(1, names.stream().filter(name -> name.startsWith("com.electronwill.night-config:core:")).count(),
                "同名库只能有一条：" + names);
        assertTrue(names.contains("dev.unimute:unimute-boot:0.1.0"), "子新增的库必须在：" + names);
        String core = merged.path("libraries").findValues("path").stream()
                .map(JsonNode::asText).filter(path -> path.endsWith("core.jar")).findFirst().orElse("");
        assertEquals("b/core.jar", core, "同名库取子那一份的路径");
    }

    @Test
    void installerOnlyLibrariesWithoutArtifactAreDropped() throws Exception {
        JsonNode merged = VersionMerge.merge(parent(), child());
        List<String> names = new ArrayList<>();
        merged.path("libraries").forEach(library -> names.add(library.path("name").asText()));

        assertFalse(names.stream().anyMatch(name -> name.contains("BINPATCH")), "无 artifact 的库必须丢弃：" + names);
    }

    @Test
    void mergedDocumentIsSelfContainedAndDeterministic() throws Exception {
        JsonNode first = VersionMerge.merge(parent(), child());
        JsonNode second = VersionMerge.merge(parent(), child());

        assertEquals(first.toString(), second.toString(), "同一输入必须给同一份文档");
        assertFalse(first.has("inheritsFrom"), "合并后的文档不再写 inheritsFrom");
        assertEquals("dev.unimute.boot.UnimuteEntry", first.path("mainClass").asText());
        assertEquals("1.20.1-unimute", first.path("id").asText());
        assertFalse(first.has("time"), "不写时间戳");
        assertFalse(first.has("releaseTime"), "不写发布时间");
        assertFalse(first.has("jar"), "不写 jar 字段");
    }

    @Test
    void perturbingOneLibraryPathChangesTheMergedDocument() throws Exception {
        JsonNode base = VersionMerge.merge(parent(), child());
        String perturbed = parent().toString().replace(
                "com/mojang/minecraft/1.20.1/minecraft-1.20.1.jar",
                "com/mojang/minecraft/1.20.1/minecraft-1.20.1-perturbed.jar");
        JsonNode changed = VersionMerge.merge(parse(perturbed), child());

        assertNotEquals(base.toString(), changed.toString(), "改了一个库的路径，合并结果必须不同（否则合并是空的）");
    }

    /**
     * 防「抽 helper 时改了行为」：{@code resolve} 的语义是命令行，仍是 **父 + 子都留着**（JVM 后写者生效），
     * 这次新增的文档去重**不许**渗进去。
     */
    @Test
    void resolveStillAppendsBothSidesWithoutDeduplication() throws Exception {
        VersionMerge.Resolution resolution = VersionMerge.resolve(
                parent(), child(), Path.of("does-not-exist", "1.20.1.jar"), List.of(), VersionMerge.Os.windowsX64());

        List<String> jvm = resolution.jvmArguments();
        assertTrue(jvm.contains("-Xmx2G"), "resolve 仍保留父的堆设置（命令行语义）：" + jvm);
        assertTrue(jvm.contains("-Xmx4G"), "resolve 仍保留子的堆设置：" + jvm);
        assertEquals("dev.unimute.boot.UnimuteEntry", resolution.mainClass(), "mainClass 依旧子覆盖父");
        assertTrue(resolution.missingLibraries().contains("1.20.1.jar"), "父 jar 不在时照旧记缺库：" + resolution.missingLibraries());
    }
}
