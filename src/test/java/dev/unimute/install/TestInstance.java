package dev.unimute.install;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** 用例夹具：在 {@code @TempDir} 里造假的实例（官方 / PCL2 / HMCL 各一套），绝不碰真实实例。 */
final class TestInstance {

    private TestInstance() {}

    static Path official(Path root) throws IOException {
        parent(root);
        Files.writeString(root.resolve("launcher_profiles.json"), """
                { "profiles": { "existing": { "name": "existing", "lastVersionId": "1.20.1" } } }
                """, StandardCharsets.UTF_8);
        common(root);
        return root;
    }

    static Path pcl2(Path root) throws IOException {
        parent(root);
        Files.createDirectories(root.resolve("PCL"));
        Files.writeString(root.resolve("PCL").resolve("Setup.ini"), "[Setup]\n", StandardCharsets.UTF_8);
        common(root);
        return root;
    }

    static Path hmcl(Path root) throws IOException {
        parent(root);
        Files.writeString(root.resolve("hmcl.json"), "{}\n", StandardCharsets.UTF_8);
        common(root);
        return root;
    }

    static Path bare(Path root) throws IOException {
        Files.createDirectories(root);
        return root;
    }

    /** 有版本目录与存档，但没有任何启动器标记（用于 INSTALL_LAUNCHER_UNRECOGNISED）。 */
    static Path noLauncher(Path root) throws IOException {
        parent(root);
        common(root);
        return root;
    }

    private static void parent(Path root) throws IOException {
        Path version = Files.createDirectories(root.resolve("versions").resolve("1.20.1"));
        Files.writeString(version.resolve("1.20.1.json"), """
                {
                  "id": "1.20.1",
                  "mainClass": "net.minecraft.client.main.Main",
                  "type": "release",
                  "assets": "5",
                  "assetIndex": { "id": "5" },
                  "javaVersion": { "component": "java-runtime-gamma", "majorVersion": 17 },
                  "libraries": [
                    { "name": "com.mojang:minecraft:1.20.1",
                      "downloads": { "artifact": { "path": "com/mojang/minecraft/1.20.1/minecraft-1.20.1.jar" } } }
                  ],
                  "arguments": {
                    "jvm": [ "-Xmx2G", "-cp", "${classpath}" ],
                    "game": [ "--username", "a", "--gameDir", "${game_directory}" ]
                  }
                }
                """, StandardCharsets.UTF_8);
    }

    private static void common(Path root) throws IOException {
        Files.createDirectories(root.resolve("mods"));
        Files.write(root.resolve("mods").resolve("example.jar"), new byte[]{1, 2, 3});
        Files.createDirectories(root.resolve("saves").resolve("world"));
        Files.write(root.resolve("saves").resolve("world").resolve("level.dat"), new byte[]{9, 9, 9});
        Files.writeString(root.resolve("options.txt"), "fov:0.5\n", StandardCharsets.UTF_8);
    }

    static Path bootJar(Path directory, String version) throws IOException {
        Path jar = directory.resolve("unimute-boot-" + version + ".jar");
        Files.write(jar, new byte[]{'P', 'K', 3, 4, 7});
        return jar;
    }

    /** 实例的「相对路径 → sha256」全量清单（含目录下的所有文件）。 */
    static Map<String, String> snapshot(Path root) throws IOException {
        Map<String, String> hashes = new LinkedHashMap<>();
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> files = new ArrayList<>();
            walk.filter(Files::isRegularFile).sorted().forEach(files::add);
            for (Path file : files) {
                hashes.put(root.relativize(file).toString().replace('\\', '/'),
                        Backup.sha256(file));
            }
        }
        return hashes;
    }
}
