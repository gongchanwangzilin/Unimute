package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 接缝的四样东西必须从「启动器实际给了什么」里认出来，而不是让用户配属性。
 *
 * <p>三条都不是纸面规矩：宿主 jar 认错 → 读不到客户端字节；自身 jar 进了库表 → 类表里出现我们自己；
 * 模组顺序不定 → 同样的目录两次运行给出两套结果。
 */
class LaunchRequestTest {

    private static Path jarWith(Path directory, String fileName, String entry, boolean withMain)
            throws IOException {
        Path jar = directory.resolve(fileName);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry(entry));
            out.write("x".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    @Test
    void hostJarIsRecognisedByContentNotByFileName(@TempDir Path root) throws IOException {
        Path client = jarWith(root, "renamed-by-player.jar", "net/minecraft/client/main/Main.class", true);
        Path library = jarWith(root, "authlib-4.0.43.jar", "com/mojang/authlib/x.class", false);
        Path self = jarWith(root, "unimute-boot-0.1.0.jar", "dev/unimute/boot/UnimuteEntry.class", false);
        Path gameDir = Files.createDirectories(root.resolve("game"));

        LaunchRequest request = LaunchRequest.resolve(
                String.join(java.io.File.pathSeparator, client.toString(), library.toString(), self.toString()),
                self, gameDir, "");

        assertEquals(client, request.hostJar());
        assertEquals(List.of(library), request.libraries(), "自身 jar 不该进库表");
        assertNull(request.mappings());
        assertTrue(request.modJars().isEmpty(), "没有 mods 目录就是零个模组，不是错误");
    }

    @Test
    void modJarsAreSortedForDeterminism(@TempDir Path root) throws IOException {
        Path client = jarWith(root, "1.20.1.jar", "net/minecraft/client/main/Main.class", true);
        Path gameDir = Files.createDirectories(root.resolve("game"));
        Path mods = Files.createDirectories(gameDir.resolve("mods"));
        jarWith(mods, "b.jar", "b/B.class", false);
        jarWith(mods, "a.jar", "a/A.class", false);
        Files.writeString(mods.resolve("readme.txt"), "not a mod", StandardCharsets.UTF_8);

        LaunchRequest request = LaunchRequest.resolve(client.toString(), client, gameDir, "");

        assertEquals(List.of("a.jar", "b.jar"),
                request.modJars().stream().map(path -> path.getFileName().toString()).toList());
    }

    @Test
    void missingClientJarIsRefusedWithACodeInsteadOfGuessing(@TempDir Path root) throws IOException {
        Path library = jarWith(root, "authlib-4.0.43.jar", "com/mojang/authlib/x.class", false);
        Path gameDir = Files.createDirectories(root.resolve("game"));

        BootRefusal refused = assertThrows(BootRefusal.class,
                () -> LaunchRequest.resolve(library.toString(), library, gameDir, ""));

        assertTrue(refused.getMessage().contains(BootCode.HOST_JAR_UNRESOLVED.text()), refused.getMessage());
    }

    @Test
    void configuredMappingsMustExist(@TempDir Path root) throws IOException {
        Path client = jarWith(root, "1.20.1.jar", "net/minecraft/client/main/Main.class", true);
        Path gameDir = Files.createDirectories(root.resolve("game"));

        BootRefusal refused = assertThrows(BootRefusal.class,
                () -> LaunchRequest.resolve(client.toString(), client, gameDir, root.resolve("absent.tiny").toString()));

        assertTrue(refused.getMessage().contains(BootCode.MAPPINGS_UNREADABLE.text()), refused.getMessage());
    }
}
