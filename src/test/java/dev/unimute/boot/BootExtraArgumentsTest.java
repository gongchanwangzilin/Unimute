package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 引导链多出来的两条入口：追加 game 参数（{@code --game-arg}，可重复）与只打印 classpath。
 *
 * <p>追加参数的位置是重点：{@code --quickPlaySingleplayer} 必须落在 json 的 game 参数<b>之后</b>，
 * 否则原版解析器先读到我们的、再被后面的 {@code --versionType} 顶掉；JVM 参数则必须留在 mainClass 之前。
 */
class BootExtraArgumentsTest {

    private static final String VERSION_JSON = """
            {
              "id": "1.20.1-extra",
              "mainClass": "net.minecraft.client.main.Main",
              "assetIndex": { "id": "5" },
              "javaVersion": { "component": "java-runtime-test", "majorVersion": 17 },
              "libraries": [
                {
                  "name": "com.example:plain:1.0",
                  "downloads": { "artifact": { "path": "com/example/plain/1.0/plain-1.0.jar" } }
                }
              ],
              "arguments": {
                "jvm": [ "-Djava.library.path=${natives_directory}", "-cp", "${classpath}" ],
                "game": [ "--username", "${auth_player_name}", "--versionType", "unimute",
                          "--launchTarget", "forgeclient" ]
              }
            }
            """;

    @Test
    void extraGameArgumentsLandAfterTheJsonOnes(@TempDir Path directory) throws IOException {
        LaunchLayout layout = layout(directory);
        VersionManifest manifest = VersionManifest.read(layout.metaRoot().resolve("versions/1.20.1-extra/1.20.1-extra.json"));
        LaunchPlan plan = CommandPlanner.plan(manifest, layout, windows(),
                CommandPlanner.Entrypoint.replaceMainClass(manifest, "dev.unimute.boot.UnimuteEntry")
                        .withGameArguments(List.of("--quickPlaySingleplayer", "probe")));

        List<String> argv = plan.argv();
        assertEquals("-Djava.library.path=" + layout.nativesDirectory("1.20.1-extra"), argv.get(1));
        assertTrue(argv.indexOf("dev.unimute.boot.UnimuteEntry") < argv.indexOf("--username"), argv.toString());
        assertEquals(List.of("--quickPlaySingleplayer", "probe"), argv.subList(argv.size() - 2, argv.size()));
    }

    @Test
    void extraJvmArgumentsStayBeforeTheMainClass(@TempDir Path directory) throws IOException {
        LaunchLayout layout = layout(directory);
        VersionManifest manifest = VersionManifest.read(layout.metaRoot().resolve("versions/1.20.1-extra/1.20.1-extra.json"));
        LaunchPlan plan = CommandPlanner.plan(manifest, layout, windows(),
                CommandPlanner.Entrypoint.replaceMainClass(manifest, "dev.unimute.boot.UnimuteEntry")
                        .with(JvmMemory.arguments("2G", "512m"), List.of()));

        List<String> argv = plan.argv();
        int main = argv.indexOf("dev.unimute.boot.UnimuteEntry");
        assertTrue(argv.indexOf("-Xmx2G") < main, argv.toString());
        assertTrue(argv.indexOf("-XX:MaxMetaspaceSize=512m") < main, argv.toString());
    }

    @Test
    void duplicatedOptionIsRefusedInsteadOfSilentlyOverwritten() throws IOException, InterruptedException {
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = BootMain.run(new String[] {"plan", "--meta", "a", "--meta", "b"},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));

        // 重复的 --meta 是命令行用法错误，不是「看过这个制品然后拒绝它」。两者在外部脚本眼里
        // 只差一个数字，但语义差一整类：EXIT_REFUSED 保留给制品级拒绝。断言不许因此变弱——
        // 下面两条仍然要求那两次 --meta 与「两次」出现在 stderr 里。
        assertEquals(BootMain.EXIT_USAGE, exit);
        assertTrue(err.toString().contains("--meta"), err.toString());
        assertTrue(err.toString().contains("两次"), err.toString());
    }

    @Test
    void classpathSubcommandPrintsTheSameEntriesAsThePlan(@TempDir Path directory) throws IOException, InterruptedException {
        LaunchLayout layout = layout(directory);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int exit = BootMain.run(new String[] {
                "classpath", "--meta", layout.metaRoot().toString(),
                "--game-dir", layout.gameDirectory().toString(),
                "--java", layout.javaExecutable().toString(), "--version", "1.20.1-extra"},
                new PrintStream(out), new PrintStream(new ByteArrayOutputStream()));

        assertEquals(BootMain.EXIT_OK, exit);
        LaunchPlan plan = CommandPlanner.plan(
                VersionManifest.read(layout.metaRoot().resolve("versions/1.20.1-extra/1.20.1-extra.json")),
                layout, windows());
        assertEquals(String.join(";", plan.classpath()), out.toString().strip());
    }

    private static LaunchTarget windows() {
        return new LaunchTarget("windows", "x86_64", ";");
    }

    private static LaunchLayout layout(Path directory) throws IOException {
        Path meta = directory.resolve("meta");
        Path versionDirectory = Files.createDirectories(meta.resolve("versions/1.20.1-extra"));
        Files.writeString(versionDirectory.resolve("1.20.1-extra.json"), VERSION_JSON);
        Files.writeString(versionDirectory.resolve("1.20.1-extra.jar"), "version-jar");
        Path library = meta.resolve("libraries/com/example/plain/1.0/plain-1.0.jar");
        Files.createDirectories(library.getParent());
        Files.writeString(library, "jar");
        Path natives = Files.createDirectories(meta.resolve("natives/1.20.1-extra"));
        Files.writeString(natives.resolve("lwjgl.dll"), "native");
        Path assets = Files.createDirectories(meta.resolve("assets"));
        Path gameDirectory = Files.createDirectories(directory.resolve("run"));
        Path java = Files.writeString(
                Files.createDirectories(meta.resolve("java_versions/java-runtime-test/bin")).resolve("java.exe"), "");
        return new LaunchLayout(meta, java, gameDirectory, assets, LaunchLayout.Auth.offlinePlaceholder());
    }
}
