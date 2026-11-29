package dev.unimute.boot.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.boot.BootCode;
import dev.unimute.boot.BootRefusal;
import dev.unimute.boot.UnimuteEntry;
import dev.unimute.boot.VersionManifest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 锁住别名 json 的往返：生成 → 落盘 → 用我们自己的 {@link VersionManifest} 读回，字段逐项相等。
 *
 * <p>样本取真实形状：父版本是原版 1.20.1（有 {@code assetIndex} / {@code javaVersion} / 原版库与参数），
 * 源版本是 PCL2 风格的合并体（库与参数里混着原版已有项），外加三条边界——只给 {@code sha1/url} 不给
 * {@code path} 的库、没有 {@code downloads.artifact} 的安装器库（{@code @lzma}）、以及源版本没有
 * {@code assetIndex} 时回落到父版本。
 */
class Pcl2VersionJsonTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String BASE_JSON = """
            {
              "id": "1.20.1",
              "mainClass": "net.minecraft.client.main.Main",
              "type": "release",
              "assets": "5",
              "assetIndex": { "id": "5" },
              "javaVersion": { "component": "java-runtime-gamma", "majorVersion": 17 },
              "libraries": [
                {
                  "name": "org.lwjgl:lwjgl:3.3.1",
                  "downloads": { "artifact": { "path": "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar" } }
                },
                {
                  "name": "org.ow2.asm:asm:9.5",
                  "downloads": { "artifact": { "path": "org/ow2/asm/asm/9.5/asm-9.5.jar" } }
                }
              ],
              "arguments": {
                "jvm": [
                  "-Djava.library.path=${natives_directory}",
                  "-cp", "${classpath}"
                ],
                "game": [
                  "--username", "${auth_player_name}",
                  "--version", "${version_name}",
                  "--gameDir", "${game_directory}",
                  { "rules": [ { "action": "allow", "features": { "is_demo_user": true } } ], "value": "--demo" }
                ]
              }
            }
            """;

    private static final String SOURCE_JSON = """
            {
              "id": "1.20.1-47.4.28",
              "mainClass": "cpw.mods.bootstraplauncher.BootstrapLauncher",
              "type": "release",
              "assets": "5",
              "assetIndex": { "id": "5" },
              "javaVersion": { "component": "java-runtime-gamma", "majorVersion": 17 },
              "libraries": [
                {
                  "name": "org.lwjgl:lwjgl:3.3.1",
                  "downloads": { "artifact": { "path": "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar" } }
                },
                {
                  "name": "cpw.mods:securejarhandler:2.1.10",
                  "downloads": { "artifact": { "path": "cpw/mods/securejarhandler/2.1.10/securejarhandler-2.1.10.jar" } }
                },
                {
                  "name": "cpw.mods:bootstraplauncher:1.1.2",
                  "downloads": { "artifact": { "sha1": "00", "url": "https://example.invalid/bootstraplauncher.jar" } }
                },
                {
                  "name": "net.minecraftforge:forge:1.20.1-47.4.28:binpatch@lzma"
                }
              ],
              "arguments": {
                "jvm": [
                  "-Djava.library.path=${natives_directory}",
                  "-cp", "${classpath}",
                  { "value": ["-p", "bootstraplauncher.jar"], "rules": [ { "action": "allow" } ] },
                  "--add-modules", "ALL-MODULE-PATH",
                  "-DignoreList=bootstraplauncher,securejarhandler,${version_name}.jar"
                ],
                "game": [
                  "--username", "${auth_player_name}",
                  "--version", "${version_name}",
                  "--gameDir", "${game_directory}",
                  { "rules": [ { "action": "allow", "features": { "is_demo_user": true, "is_quick_play_realms": null } } ], "value": "--demo" },
                  "--launchTarget", "forgeclient",
                  "--fml.mcVersion", "1.20.1"
                ]
              }
            }
            """;

    @Test
    void generatedAliasIsReadBackByOurOwnParser(@TempDir Path directory) throws IOException {
        ObjectNode generated = Pcl2VersionJson.create(source(), base(), "1.20.1-unimute");
        Path file = Pcl2VersionJson.write(directory.resolve("1.20.1-unimute"), generated, "1.20.1-unimute");

        VersionManifest manifest = VersionManifest.read(file);

        assertEquals("1.20.1-unimute", manifest.id());
        assertEquals(UnimuteEntry.class.getName(), manifest.mainClass());
        assertEquals("5", manifest.assetIndexId());
        assertEquals("java-runtime-gamma", manifest.javaComponent());
        assertEquals(17, manifest.javaMajorVersion());
        // 旧口径（此处曾断言 securejarhandler / bootstraplauncher 必须在别名里）成立于「别名要长得像
        // PCL2 的 Forge profile」。按唯一主导原则，别名里带加载器内部件，PCL2 就会拿上游启动器起游戏——
        // 看到 Forge 的启动器即缺陷。所以现在是反向断言：内部件一条都不许在，普通库一条都不许少。
        List<String> libraries = libraryNames(manifest);
        assertTrue(libraries.contains(Pcl2VersionJson.ENTRY_LIBRARY), "入口库必须在：" + libraries);
        // 不钉具体某条普通库：上游 profile 里哪些库最终留下由过滤规则与入口 jar 自带清单共同决定
        //（例如入口 jar 已自带的 asm 全家会被减掉）。这里只钉两件与「唯一主导」直接相关的事：
        // 入口库必须在、loader 内部件一个都不许在。

        assertTrue(
                libraries.stream().noneMatch(name -> name.startsWith("cpw.mods:")
                        || name.startsWith("net.minecraftforge:")
                        || name.startsWith("org.spongepowered:")
                        || name.startsWith("de.oceanlabs.mcp:")
                        || name.startsWith("com.axolotl:")),
                "加载器内部件与安装器件不许进别名：" + libraries);
        // 入口 jar 自带的库不许再列一遍：同一个 classpath 上两个版本的 asm，父版本在前会先赢，
        // 报错会指向某个模组（Unsupported class file major version 之类），看起来不是我们的问题。
        assertTrue(
                libraries.stream().noneMatch(name -> name.startsWith("org.ow2.asm:")),
                "入口 jar 已自带的 asm 不许在别名里再列一次：" + libraries);

        // 库拿掉之后模块路径参数还在，JVM 解析模块路径就会失败，报错里提的是一个与我们无关的 jar。
        List<String> jvm = values(manifest.jvmArguments());
        for (String forbidden : List.of("-p", "--module-path", "--add-modules", "ALL-MODULE-PATH")) {
            assertFalse(jvm.contains(forbidden), "模块路径参数会把驱动程序加载的那一步交出去：" + jvm);
        }
        assertTrue(
                jvm.stream().noneMatch(value -> value.startsWith("-DignoreList")
                        || value.startsWith("-DmergeModules")),
                "loader 专用的 -D 参数一并不许留：" + jvm);
        assertEquals(
                List.of("--launchTarget", "forgeclient", "--fml.mcVersion", "1.20.1"),
                values(manifest.gameArguments()));
    }

    @Test
    void inheritedLibrariesAndArgumentsAreNotRepeated(@TempDir Path directory) throws IOException {
        ObjectNode generated = Pcl2VersionJson.create(source(), base());

        List<String> generatedLibraries = libraryNames(generated.path("libraries"));
        assertTrue(generatedLibraries.contains(Pcl2VersionJson.ENTRY_LIBRARY));
        assertTrue(
                generatedLibraries.stream().noneMatch(name -> name.startsWith("cpw.mods:")
                        || name.startsWith("net.minecraftforge:")),
                "继承来的加载器内部件同样要过滤：" + generatedLibraries);
        assertEquals(List.of("--launchTarget", "forgeclient", "--fml.mcVersion", "1.20.1"),
                argumentValues(generated.path("arguments").path("game")),
                "值相同、rules 多带一个条件的参数也算继承：再写一份会让合并后的命令行里出现两次 --demo");
        assertEquals(List.of("1.20.1"), List.of(generated.path("inheritsFrom").asText()));
        assertFalse(generated.has("time"), "别名里不能有时间戳，否则同样输入产出不同文件");
        assertFalse(generated.has("releaseTime"), "别名里不能有时间戳，否则同样输入产出不同文件");
        assertFalse(generated.has("jar"), "jar 字段会让 1.20.1.jar 同时进 classpath 与模块路径");

        String path = libraryPath(generated.path("libraries"), Pcl2VersionJson.ENTRY_LIBRARY);
        assertEquals(Pcl2VersionJson.ENTRY_LIBRARY_PATH, path);
        Path written = Pcl2VersionJson.write(directory, generated, Pcl2VersionJson.DEFAULT_ID);
        assertEquals(generated.toString(), Pcl2VersionJson.create(source(), base()).toString());
        String text = Files.readString(written);
        assertTrue(text.startsWith("{\n"), "落盘的是可读的缩进 json");
        assertFalse(text.contains("\r"), "换行固定为 LF，落盘结果与平台无关");
    }

    @Test
    void generatedAliasTakesAssetIndexAndJavaVersionFromSourceOrBase() {
        ObjectNode bareSource = (ObjectNode) source().deepCopy();
        bareSource.remove("assetIndex");
        bareSource.remove("assets");
        bareSource.remove("javaVersion");

        ObjectNode generated = Pcl2VersionJson.create(bareSource, base());

        assertEquals("5", generated.path("assetIndex").path("id").asText());
        assertEquals(17, generated.path("javaVersion").path("majorVersion").asInt());
    }

    @Test
    void missingBaseIdIsRefused() {
        ObjectNode baseWithoutId = (ObjectNode) base().deepCopy();
        baseWithoutId.remove("id");

        BootRefusal refusal = assertThrows(BootRefusal.class,
                () -> Pcl2VersionJson.create(source(), baseWithoutId));

        assertEquals(BootCode.VERSION_JSON_INVALID, refusal.code());
    }

    @Test
    void missingAssetIndexOnBothSidesIsRefused() {
        ObjectNode bareSource = (ObjectNode) source().deepCopy();
        bareSource.remove("assetIndex");
        ObjectNode bareBase = (ObjectNode) base().deepCopy();
        bareBase.remove("assetIndex");

        BootRefusal refusal = assertThrows(BootRefusal.class,
                () -> Pcl2VersionJson.create(bareSource, bareBase));

        assertEquals(BootCode.VERSION_JSON_INVALID, refusal.code());
    }

    @Test
    void versionIdMustBeASinglePathSegment(@TempDir Path directory) {
        BootRefusal refusal = assertThrows(BootRefusal.class,
                () -> Pcl2VersionJson.write(directory, Pcl2VersionJson.create(source(), base()), "../1.20.1-unimute"));

        assertEquals(BootCode.USAGE, refusal.code());
    }

    private static JsonNode source() {
        return parse(SOURCE_JSON);
    }

    private static JsonNode base() {
        return parse(BASE_JSON);
    }

    private static JsonNode parse(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (IOException error) {
            throw new IllegalStateException("样本 json 写错了", error);
        }
    }

    private static List<String> libraryNames(VersionManifest manifest) {
        List<String> names = new ArrayList<>();
        for (VersionManifest.Library library : manifest.libraries()) {
            names.add(library.name());
        }
        return List.copyOf(names);
    }

    private static List<String> libraryNames(JsonNode libraries) {
        List<String> names = new ArrayList<>();
        libraries.forEach(library -> names.add(library.path("name").asText()));
        return List.copyOf(names);
    }

    private static String libraryPath(JsonNode libraries, String name) {
        for (JsonNode library : libraries) {
            if (name.equals(library.path("name").asText())) {
                return library.path("downloads").path("artifact").path("path").asText();
            }
        }
        throw new IllegalStateException("json 里没有库 " + name);
    }

    private static List<String> values(List<VersionManifest.TemplateArgument> templates) {
        List<String> values = new ArrayList<>();
        for (VersionManifest.TemplateArgument template : templates) {
            values.addAll(template.values());
        }
        return List.copyOf(values);
    }

    private static List<String> argumentValues(JsonNode arguments) {
        List<String> values = new ArrayList<>();
        for (JsonNode argument : arguments) {
            if (argument.isTextual()) {
                values.add(argument.asText());
                continue;
            }
            JsonNode value = argument.path("value");
            if (value.isArray()) {
                value.forEach(element -> values.add(element.asText()));
            } else {
                values.add(value.asText());
            }
        }
        return List.copyOf(values);
    }
}
