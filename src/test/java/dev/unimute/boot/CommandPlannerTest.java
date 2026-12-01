package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「版本 json → 命令行」这条纯函数行为的锁：同一份 json、同一个布局、同一个目标平台，得到的实参列表逐项相等。
 *
 * <p>样本是合成的版本 json，覆盖真实的三种形态：无条件参数、只在 osx 放行的参数、只在 feature 打开时出现的参数；
 * 库覆盖「给了 artifact.path」与「只给坐标、路径要按 maven 约定推」两种。断言写死整条 argv，
 * 任何一个环节（规则口径、路径推导、占位符绑定、classpath 顺序）变了都会在这里失败。
 */
class CommandPlannerTest {

    private static final String VERSION_JSON = """
            {
              "id": "1.20.1-test",
              "mainClass": "cpw.mods.bootstraplauncher.BootstrapLauncher",
              "assetIndex": { "id": "5" },
              "javaVersion": { "component": "java-runtime-test", "majorVersion": 17 },
              "libraries": [
                {
                  "name": "com.example:plain:1.0",
                  "downloads": { "artifact": { "path": "com/example/plain/1.0/plain-1.0.jar" } },
                  "include_in_classpath": true
                },
                {
                  "name": "org.example:derived:2.0:natives-windows",
                  "downloads": { "artifact": { "sha1": "00", "url": "https://example.invalid" } },
                  "include_in_classpath": true
                },
                {
                  "name": "com.example:osx-only:1.0",
                  "downloads": { "artifact": { "path": "com/example/osx-only/1.0/osx-only-1.0.jar" } },
                  "rules": [ { "action": "allow", "os": { "name": "osx" } } ]
                }
              ],
              "arguments": {
                "jvm": [
                  "-Xss1M",
                  { "rules": [ { "action": "allow", "os": { "name": "osx" } } ], "value": "-XstartOnFirstThread" },
                  "-Djava.library.path=${natives_directory}",
                  "-cp",
                  "${classpath}"
                ],
                "game": [
                  "--username", "${auth_player_name}",
                  "--version", "${version_name}",
                  "--gameDir", "${game_directory}",
                  "--assetsDir", "${assets_root}",
                  "--assetIndex", "${assets_index_name}",
                  "--accessToken", "${auth_access_token}",
                  { "rules": [ { "action": "allow", "features": { "is_demo_user": true } } ], "value": "--demo" },
                  "--launchTarget", "forgeclient"
                ]
              }
            }
            """;

    /**
     * 目标平台是 Windows：osx 专属参数与库消失，features 全关的 --demo 消失，classpath 按 json 顺序。
     *
     * <p>版本 jar <b>不在 -cp 上</b>（接缝：游戏类只由宿主加载器从文件里打开），路径改由
     * {@code -Dunimute.hostJar} 交给接缝。
     */
    @Test
    void versionJsonIsRenderedIntoTheExactCommandLine(@TempDir Path directory) throws IOException {
        Path meta = directory.resolve("meta");
        Path versionDirectory = Files.createDirectories(meta.resolve("versions/1.20.1-test"));
        Files.writeString(versionDirectory.resolve("1.20.1-test.json"), VERSION_JSON);
        Path versionJar = Files.writeString(versionDirectory.resolve("1.20.1-test.jar"), "version-jar");
        Path plain = jar(meta.resolve("libraries/com/example/plain/1.0/plain-1.0.jar"));
        Path derived = jar(meta.resolve("libraries/org/example/derived/2.0/derived-2.0-natives-windows.jar"));
        Path natives = Files.createDirectories(meta.resolve("natives/1.20.1-test"));
        Files.writeString(natives.resolve("lwjgl.dll"), "native");
        Path assets = Files.createDirectories(meta.resolve("assets"));
        Path gameDirectory = Files.createDirectories(directory.resolve("run"));
        Path java = Files.writeString(
                Files.createDirectories(meta.resolve("java_versions/java-runtime-test/bin")).resolve("java.exe"), "");

        LaunchLayout layout = new LaunchLayout(
                meta, java, gameDirectory, assets, LaunchLayout.Auth.offlinePlaceholder());
        LaunchPlan plan = CommandPlanner.plan(
                VersionManifest.read(versionDirectory.resolve("1.20.1-test.json")),
                layout,
                new LaunchTarget("windows", "x86_64", ";"));

        assertEquals(List.of(
                java.toString(),
                "-Xss1M",
                "-Djava.library.path=" + natives,
                "-cp",
                String.join(";", plain.toString(), derived.toString()),
                "-D" + LaunchRequest.HOST_JAR_PROPERTY + "=" + versionJar,
                // 这三行是 planner 在「json 派生参数之后、入口点自身额外 JVM 参数之前」插进去的编码参数。
                // 次序是 planner 的性质，不是这份夹具的性质：这个夹具不带额外参数，所以它们紧挨 hostJar；
                // 若哪天夹具带上 -Dunimute.bootstrap.main，这三行会落到那一行之后。
                "-Dfile.encoding=UTF-8",
                "-Dstdout.encoding=UTF-8",
                "-Dstderr.encoding=UTF-8",
                "cpw.mods.bootstraplauncher.BootstrapLauncher",
                "--username", "Player",
                "--version", "1.20.1-test",
                "--gameDir", gameDirectory.toString(),
                "--assetsDir", assets.toString(),
                "--assetIndex", "5",
                "--accessToken", "0",
                "--launchTarget", "forgeclient"), plan.argv());
        assertEquals("cpw.mods.bootstraplauncher.BootstrapLauncher", plan.mainClass());
        assertEquals(natives, plan.nativesDirectory());
        assertFalse(plan.classpath().contains(versionJar.toString()),
                "客户端 jar 出现在启动 classpath 上，等于接缝有两半: " + plan.classpath());
    }

    private static Path jar(Path path) throws IOException {
        Files.createDirectories(path.getParent());
        return Files.writeString(path, "jar");
    }
}
