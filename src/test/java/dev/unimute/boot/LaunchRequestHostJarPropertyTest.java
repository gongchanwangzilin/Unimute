package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * 客户端 jar 退出启动 classpath 之后，接缝仍要认得它——但只能从 {@code -Dunimute.hostJar} 这条路上认。
 *
 * <p>这条锁三件事：①属性给了就按属性走，不再要求它在 {@code -cp} 上；②它就算真在 {@code -cp} 上
 * （别的启动器会自己把版本 jar 放上去）也绝不当库进类表；③属性给了错的东西要带码拒绝，
 * 不许「先拿它往下跑，运行期再看」。
 */
class LaunchRequestHostJarPropertyTest {

    private static Path jarWith(Path directory, String fileName, String entry) throws IOException {
        Path jar = directory.resolve(fileName);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry(entry));
            out.write("x".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
        return jar;
    }

    private static Path clientJar(Path directory) throws IOException {
        return jarWith(directory, "1.20.1.jar", "net/minecraft/client/main/Main.class");
    }

    private static Path libraryJar(Path directory) throws IOException {
        return jarWith(directory, "authlib-4.0.43.jar", "com/mojang/authlib/Component.class");
    }

    @Test
    void hostJarComesFromThePropertyWhenItIsNotOnTheClasspath(@TempDir Path root) throws IOException {
        Path client = clientJar(root);
        Path library = libraryJar(root);
        Path gameDir = Files.createDirectories(root.resolve("game"));

        LaunchRequest request = LaunchRequest.resolve(
                library.toString(), null, gameDir, "", client.toString());

        assertEquals(client, request.hostJar(), "属性给的那只 jar 就该是宿主 jar");
        assertEquals(List.of(library), request.libraries());
    }

    /** 属性给的 jar 恰好也在 {@code -cp} 上（PCL2 这类启动器自己会放）：认它，但不许把它当库。 */
    @Test
    void propertyJarIsNeverTreatedAsALibraryEvenWhenItIsOnTheClasspath(@TempDir Path root) throws IOException {
        Path client = clientJar(root);
        Path library = libraryJar(root);
        Path gameDir = Files.createDirectories(root.resolve("game"));

        LaunchRequest request = LaunchRequest.resolve(
                String.join(java.io.File.pathSeparator, client.toString(), library.toString()),
                null, gameDir, "", client.toString());

        assertEquals(client, request.hostJar());
        assertEquals(List.of(library), request.libraries(), "客户端 jar 进了库表，类表就会带上一份不该存在的类: "
                + request.libraries());
    }

    @Test
    void propertyPointingAtANonGameJarIsRefusedWithACode(@TempDir Path root) throws IOException {
        Path library = libraryJar(root);
        Path gameDir = Files.createDirectories(root.resolve("game"));

        BootRefusal refused = assertThrows(BootRefusal.class,
                () -> LaunchRequest.resolve(library.toString(), null, gameDir, "", library.toString()));

        assertTrue(refused.getMessage().contains(BootCode.HOST_JAR_UNRESOLVED.text()), refused.getMessage());
        assertTrue(refused.getMessage().contains(LaunchRequest.HOST_JAR_PROPERTY), "拒绝行要点名是哪条属性给的: "
                + refused.getMessage());
    }

    @Test
    void propertyPointingAtAMissingFileIsRefusedWithACode(@TempDir Path root) throws IOException {
        Path library = libraryJar(root);
        Path gameDir = Files.createDirectories(root.resolve("game"));
        Path absent = root.resolve("absent-1.20.1.jar");

        BootRefusal refused = assertThrows(BootRefusal.class,
                () -> LaunchRequest.resolve(library.toString(), null, gameDir, "", absent.toString()));

        assertTrue(refused.getMessage().contains(BootCode.HOST_JAR_UNRESOLVED.text()), refused.getMessage());
    }

    /** 属性与 classpath 都没有客户端 jar：拒绝时要说清两条路都试过，不许只说「找不到」。 */
    @Test
    void bothRoutesMissingNamesTheProperty(@TempDir Path root) throws IOException {
        Path library = libraryJar(root);
        Path gameDir = Files.createDirectories(root.resolve("game"));

        BootRefusal refused = assertThrows(BootRefusal.class,
                () -> LaunchRequest.resolve(library.toString(), null, gameDir, "", ""));

        assertTrue(refused.getMessage().contains(LaunchRequest.HOST_JAR_PROPERTY), refused.getMessage());
    }
}
