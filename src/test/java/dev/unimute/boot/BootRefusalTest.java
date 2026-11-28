package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「找不到 java / 缺 jar 时给明确拒绝而不是空指针」的锁。
 *
 * <p>两个场景都断言抛出的是 {@link BootRefusal} 而不是 {@link NullPointerException}，并且 detail 里点名
 * 缺的是什么：java 场景点名被检查过的运行时目录，jar 场景点名缺失库的相对路径。
 */
class BootRefusalTest {

    private static final LaunchTarget WINDOWS = new LaunchTarget("windows", "x86_64", ";");

    /** meta 里只有一个没有 {@code bin/java} 的运行时，以及一份点名了不存在库的版本 json。 */
    @Test
    void missingJavaRuntimeAndMissingLibraryJarAreRefusedWithCodeAndPath(@TempDir Path directory) throws IOException {
        Path javaVersions = Files.createDirectories(directory.resolve("meta/java_versions/runtime-without-java"));
        Files.writeString(javaVersions.resolve("release"), "JAVA_VERSION=\"17.0.8\"\n");

        BootRefusal javaMissing = assertThrows(BootRefusal.class,
                () -> JavaRuntime.locate(javaVersions, 17, WINDOWS));

        assertEquals(BootCode.JAVA_RUNTIME_MISSING, javaMissing.code());
        assertTrue(javaMissing.detail().contains("runtime-without-java"), javaMissing.detail());
        assertTrue(javaMissing.detail().contains(">= 17"), javaMissing.detail());

        Path meta = directory.resolve("meta");
        Path versionDirectory = Files.createDirectories(meta.resolve("versions/1.20.1-test"));
        Files.writeString(versionDirectory.resolve("1.20.1-test.json"), """
                {
                  "id": "1.20.1-test",
                  "mainClass": "cpw.mods.bootstraplauncher.BootstrapLauncher",
                  "assetIndex": { "id": "5" },
                  "javaVersion": { "component": "java-runtime-test", "majorVersion": 17 },
                  "libraries": [
                    {
                      "name": "com.example:plain:1.0",
                      "downloads": { "artifact": { "path": "com/example/plain/1.0/plain-1.0.jar" } }
                    }
                  ],
                  "arguments": { "jvm": [ "-cp", "${classpath}" ], "game": [ "--version", "${version_name}" ] }
                }
                """);
        Files.writeString(versionDirectory.resolve("1.20.1-test.jar"), "version-jar");
        Files.createDirectories(meta.resolve("natives/1.20.1-test"));
        Files.writeString(meta.resolve("natives/1.20.1-test/lwjgl.dll"), "native");
        Path assets = Files.createDirectories(meta.resolve("assets"));
        Path gameDirectory = Files.createDirectories(directory.resolve("run"));
        Path java = Files.writeString(
                Files.createDirectories(meta.resolve("java_versions/java-runtime-test/bin")).resolve("java.exe"), "");
        LaunchLayout layout = new LaunchLayout(meta, java, gameDirectory, assets, LaunchLayout.Auth.offlinePlaceholder());

        BootRefusal jarMissing = assertThrows(BootRefusal.class, () -> CommandPlanner.plan(
                VersionManifest.read(versionDirectory.resolve("1.20.1-test.json")), layout, WINDOWS));

        assertEquals(BootCode.LIBRARY_JAR_MISSING, jarMissing.code());
        assertTrue(jarMissing.detail().contains("com/example/plain/1.0/plain-1.0.jar"), jarMissing.detail());
    }
}
