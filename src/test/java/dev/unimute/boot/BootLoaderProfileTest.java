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
 * 启动入口的硬闸：第三方加载器的 profile 不许当启动入口。
 *
 * <p>锁三件事：
 * <ol>
 *   <li>Forge 的 {@code BootstrapLauncher} 与 Fabric 的 {@code KnotClient} 被拒绝，码是
 *       {@code BOOT_LOADER_PROFILE_REFUSED}；</li>
 *   <li>原版 profile（{@code net.minecraft.client.main.Main}）放行；</li>
 *   <li>换入口时，被换掉的原版 mainClass 通过 {@code -Dunimute.bootstrap.main} 传给 {@link UnimuteEntry}
 *       ——原版 profile 没有模块路径，入口只能靠这条属性知道该把参数交给谁。</li>
 * </ol>
 */
class BootLoaderProfileTest {

    private static final String LOADER_JSON = """
            {
              "id": "%s",
              "mainClass": "%s",
              "assetIndex": { "id": "5" },
              "javaVersion": { "component": "java-runtime-test", "majorVersion": 17 },
              "libraries": [],
              "arguments": {
                "jvm": [ "-Djava.library.path=${natives_directory}", "-cp", "${classpath}" ],
                "game": [ "--username", "${auth_player_name}", "--version", "${version_name}" ]
              }
            }
            """;

    @Test
    void forgeBootstrapProfileIsRefused(@TempDir Path directory) throws IOException, InterruptedException {
        String err = plan(directory, "cpw.mods.bootstraplauncher.BootstrapLauncher", new ByteArrayOutputStream());
        assertTrue(err.contains("BOOT_LOADER_PROFILE_REFUSED"), err);
    }

    @Test
    void fabricKnotProfileIsRefused(@TempDir Path directory) throws IOException, InterruptedException {
        String err = plan(directory, "net.fabricmc.loader.impl.launch.knot.KnotClient", new ByteArrayOutputStream());
        assertTrue(err.contains("BOOT_LOADER_PROFILE_REFUSED"), err);
    }

    @Test
    void loaderLibraryOnTheClasspathIsRefused(@TempDir Path directory) throws IOException, InterruptedException {
        LaunchLayout layout = layout(directory, "net.minecraft.client.main.Main");
        Path forgeJar = layout.metaRoot().resolve("libraries/net/minecraftforge/fmlloader/1.0/fmlloader-1.0.jar");
        Files.createDirectories(forgeJar.getParent());
        Files.writeString(forgeJar, "jar");
        Files.writeString(layout.metaRoot().resolve("versions/1.20.1/1.20.1.json"), """
                {
                  "id": "1.20.1",
                  "mainClass": "net.minecraft.client.main.Main",
                  "assetIndex": { "id": "5" },
                  "javaVersion": { "component": "java-runtime-test", "majorVersion": 17 },
                  "libraries": [ {
                    "name": "net.minecraftforge:fmlloader:1.0",
                    "downloads": { "artifact": { "path": "net/minecraftforge/fmlloader/1.0/fmlloader-1.0.jar" } }
                  } ],
                  "arguments": {
                    "jvm": [ "-cp", "${classpath}" ],
                    "game": [ "--username", "${auth_player_name}" ]
                  }
                }
                """);

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = BootMain.run(new String[] {
                "plan", "--meta", layout.metaRoot().toString(), "--game-dir", layout.gameDirectory().toString(),
                "--java", layout.javaExecutable().toString(), "--version", "1.20.1"},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));

        assertEquals(BootMain.EXIT_REFUSED, exit, err.toString());
        assertTrue(err.toString().contains("BOOT_LOADER_LIBRARY_REFUSED"), err.toString());
    }

    @Test
    void vanillaProfileIsPlanned(@TempDir Path directory) throws IOException, InterruptedException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        String err = plan(directory, "net.minecraft.client.main.Main", out);
        assertEquals("", err.strip());
        assertTrue(out.toString().contains("net.minecraft.client.main.Main"), out.toString());
    }

    @Test
    void swappedEntryCarriesTheVanillaMainClassAsAProperty(@TempDir Path directory)
            throws IOException, InterruptedException {
        LaunchLayout layout = layout(directory, "net.minecraft.client.main.Main");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int exit = BootMain.run(new String[] {
                "swap", "--meta", layout.metaRoot().toString(), "--game-dir", layout.gameDirectory().toString(),
                "--java", layout.javaExecutable().toString(), "--version", "1.20.1"},
                new PrintStream(out), new PrintStream(new ByteArrayOutputStream()));

        assertEquals(BootMain.EXIT_OK, exit);
        String command = out.toString();
        assertTrue(command.contains("-Dunimute.bootstrap.main=net.minecraft.client.main.Main"), command);
        assertTrue(command.contains("dev.unimute.boot.UnimuteEntry"), command);
        assertTrue(command.contains("-Xmx" + JvmMemory.DEFAULT_MAX_HEAP), command);
    }

    private static String plan(Path directory, String mainClass, ByteArrayOutputStream out)
            throws IOException, InterruptedException {
        LaunchLayout layout = layout(directory, mainClass);
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = BootMain.run(new String[] {
                "plan", "--meta", layout.metaRoot().toString(), "--game-dir", layout.gameDirectory().toString(),
                "--java", layout.javaExecutable().toString(), "--version", "1.20.1"},
                new PrintStream(out), new PrintStream(err));
        if (mainClass.contains("client.main")) {
            assertEquals(BootMain.EXIT_OK, exit, err.toString());
        } else {
            assertEquals(BootMain.EXIT_REFUSED, exit, err.toString());
        }
        return err.toString();
    }

    private static LaunchLayout layout(Path directory, String mainClass) throws IOException {
        Path meta = directory.resolve("meta");
        Path versionDirectory = Files.createDirectories(meta.resolve("versions/1.20.1"));
        Files.writeString(versionDirectory.resolve("1.20.1.json"),
                LOADER_JSON.formatted("1.20.1", mainClass));
        Files.writeString(versionDirectory.resolve("1.20.1.jar"), "version-jar");
        Path natives = Files.createDirectories(meta.resolve("natives/1.20.1"));
        Files.writeString(natives.resolve("lwjgl.dll"), "native");
        Path assets = Files.createDirectories(meta.resolve("assets"));
        Path gameDirectory = Files.createDirectories(directory.resolve("run"));
        Path java = Files.writeString(
                Files.createDirectories(meta.resolve("java_versions/java-runtime-test/bin")).resolve("java.exe"), "");
        return new LaunchLayout(meta, java, gameDirectory, assets, LaunchLayout.Auth.offlinePlaceholder());
    }
}
