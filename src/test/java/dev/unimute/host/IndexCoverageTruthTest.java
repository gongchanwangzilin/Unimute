package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 视野自述那一行（{@code host-index coverage=…}）必须由实际读到的清单算出来，不许是一个字面常量。
 *
 * <p>为什么这条值得单独一条用例：本行唯一的用途是「当我们把『目标找不到』判给模组时，说明我们的视野从哪儿来」。
 * 写死 {@code HOST_COMPLETE} 的后果不是少一个功能，是让一句我们没资格说的话去给归因背书——
 * 我们的视野缺口会被记成模组缺陷，玩家去找模组作者，作者说不是他的问题。
 *
 * <p>三向都测：清单齐全（{@code HOST_COMPLETE}）/ 清单缺条（{@code HOST_INCOMPLETE} 且点名缺几条）/
 * 没有清单（{@code HOST_UNKNOWN}）。只测一边的判据，通常是从没触发过的那个方向。
 */
class IndexCoverageTruthTest {

    @Test
    void aManifestWhoseEveryEntryResolvedIsTheOnlyThingThatSaysComplete(@TempDir Path directory) throws Exception {
        Path libraries = Files.createDirectories(directory.resolve("libraries"));
        Map<String, String> declared = new LinkedHashMap<>();
        declared.put("g:a:1", "g/a/1/a-1.jar");
        touch(libraries, declared.get("g:a:1"));
        Path json = versionJson(directory, declared);

        LoaderMain.ResolvedLibraries resolved = resolve(json, libraries);

        assertEquals(1, resolved.manifest().orElseThrow().declared(), "清单声明一条: " + resolved);
        assertEquals(1, resolved.manifest().orElseThrow().resolved(), "那一条必须解析成文件: " + resolved);
        String line = LoaderMain.provenanceLine(resolved.jars(), 2, resolved.manifest());
        assertTrue(line.contains("coverage=HOST_COMPLETE"), "齐了才许说完整: " + line);
        assertFalse(line.contains("HOST_UNKNOWN"), "有清单时不许说算不出: " + line);
        assertEquals("host-index coverage=HOST_COMPLETE libs=1 source=client-jar+libraries"
                        + " provenance=none indexed=2",
                line, "齐全时这一行的措辞是既有报表与用例钉住的那一句，不许加尾巴");
    }

    @Test
    void aManifestMissingAnEntrySaysIncompleteAndNamesHowMany(@TempDir Path directory) throws Exception {
        Path libraries = Files.createDirectories(directory.resolve("libraries"));
        Map<String, String> declared = new LinkedHashMap<>();
        declared.put("g:a:1", "g/a/1/a-1.jar");
        declared.put("g:b:1", "g/b/1/b-1.jar");
        touch(libraries, declared.get("g:a:1"));
        Path json = versionJson(directory, declared);

        LoaderMain.ResolvedLibraries resolved = resolve(json, libraries);

        assertEquals(2, resolved.manifest().orElseThrow().declared(), "清单声明两条: " + resolved);
        assertEquals(1, resolved.manifest().orElseThrow().resolved(), "只有一条在盘上: " + resolved);
        String line = LoaderMain.provenanceLine(resolved.jars(), 7, resolved.manifest());
        assertTrue(line.contains("coverage=HOST_INCOMPLETE"), "缺一条就不许说完整: " + line);
        assertTrue(line.contains("declared=2 resolved=1 missing=1"), "缺几条必须能点名: " + line);
        assertFalse(line.contains("HOST_COMPLETE"), "缺条时不许出现「完整」这一档: " + line);
    }

    @Test
    void noManifestAtAllSaysUnknownInsteadOfComplete(@TempDir Path directory) throws Exception {
        Path libraries = Files.createDirectories(directory.resolve("libraries"));

        LoaderMain.ResolvedLibraries resolved =
                LoaderMain.resolveLibraries(null, List.of(libraries), quiet(), false);

        assertTrue(resolved.manifest().isEmpty(), "没有版本 json 时条数未知: " + resolved);
        String line = LoaderMain.provenanceLine(resolved.jars(), 0, resolved.manifest());
        assertTrue(line.contains("coverage=HOST_UNKNOWN"), "算不出来就写算不出: " + line);
        assertTrue(line.contains("declared=?"), "未知要显式写成 ?: " + line);
        assertFalse(line.contains("HOST_COMPLETE"), "没有清单时不许替自己作证: " + line);
    }

    @Test
    void anExplicitJarListIsItsOwnManifest(@TempDir Path directory) {
        // 调用方直接递来一整份 jar 清单（没有版本 json）：这一份就是它声明的全部，
        // 这时「完整」是有依据的，与本用例之外的「没有清单」是两件事。
        List<Path> jars = List.of(directory.resolve("a.jar"), directory.resolve("b.jar"));

        String line = LoaderMain.provenanceLine(jars, 9, java.util.Optional.of(LoaderMain.LibraryManifest.of(jars)));

        assertTrue(line.contains("coverage=HOST_COMPLETE"), "递来的清单全在索引里: " + line);
        assertTrue(line.contains("libs=2"), "解析件数照实印: " + line);
    }

    private static LoaderMain.ResolvedLibraries resolve(Path versionJson, Path libraries) throws Exception {
        return LoaderMain.resolveLibraries(versionJson, List.of(libraries), quiet(), false);
    }

    private static PrintStream quiet() {
        return new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
    }

    private static void touch(Path libraries, String relative) throws Exception {
        Path jar = libraries.resolve(relative);
        Files.createDirectories(jar.getParent());
        Files.write(jar, new byte[0]);
    }

    /** 版本 json：{@code name} 是 maven 坐标，值是我们希望它在 {@code libraries/} 下的相对路径。 */
    private static Path versionJson(Path directory, Map<String, String> libraries) throws Exception {
        Path versions = Files.createDirectories(directory.resolve("versions").resolve("1.20.1"));
        Path json = versions.resolve("1.20.1.json");
        StringBuilder body = new StringBuilder("{\"libraries\":[");
        boolean first = true;
        for (Map.Entry<String, String> library : libraries.entrySet()) {
            if (!first) {
                body.append(',');
            }
            first = false;
            body.append("{\"name\":\"").append(library.getKey())
                    .append("\",\"downloads\":{\"artifact\":{\"path\":\"").append(library.getValue())
                    .append("\"}}}");
        }
        body.append("]}");
        Files.writeString(json, body.toString(), StandardCharsets.UTF_8);
        return json;
    }
}
