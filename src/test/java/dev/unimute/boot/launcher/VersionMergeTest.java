package dev.unimute.boot.launcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.boot.BootRefusal;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 合并语义的四件事：父在前子在后、rules 真过滤、缺库要报出来、入口与 bootstrap-main 缺一不可。
 *
 * <p>这几条都不是纸面规矩：前两条决定命令行对不对（顺序错了游戏起不来），
 * 后两条决定我们能不能在**不弹窗口**的前提下说出「这份别名是残的」。
 */
class VersionMergeTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static ObjectNode version(String id, String mainClass) {
        ObjectNode node = MAPPER.createObjectNode();
        node.put("id", id);
        node.put("mainClass", mainClass);
        node.putObject("assetIndex").put("id", "5");
        node.putArray("libraries");
        node.putObject("arguments").putArray("jvm").add("-Djava.library.path=${natives_directory}");
        node.putObject("arguments").putArray("game").add("--username").add("${auth_player_name}");
        return node;
    }

    private static void library(ObjectNode version, String name, String path) {
        ObjectNode library = version.withArray("libraries").addObject();
        library.put("name", name);
        library.putObject("downloads").putObject("artifact").put("path", path);
    }

    private static Path touch(Path root, String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x", StandardCharsets.UTF_8);
        return file;
    }

    @Test
    void classpathKeepsParentJarFirstThenParentLibrariesThenAliasLibraries(@TempDir Path root) throws IOException {
        Path libraries = root.resolve("libraries");
        Path parentJar = touch(root, "versions/1.20.1/1.20.1.jar");
        Path clientLib = touch(libraries, "com/mojang/authlib/4.0.43/authlib-4.0.43.jar");
        Path ourJar = touch(root.resolve("alias-libraries"),
                "dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar");

        ObjectNode parent = version("1.20.1", "net.minecraft.client.main.Main");
        library(parent, "com.mojang:authlib:4.0.43", "com/mojang/authlib/4.0.43/authlib-4.0.43.jar");
        ObjectNode alias = version("1.20.1-unimute", "dev.unimute.boot.UnimuteEntry");
        alias.put("inheritsFrom", "1.20.1");
        library(alias, "dev.unimute:unimute-boot:0.1.0", "dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar");

        VersionMerge.Resolution resolved = VersionMerge.resolve(parent, alias, parentJar,
                List.of(libraries, root.resolve("alias-libraries")), VersionMerge.Os.windowsX64());

        assertEquals(List.of(parentJar, clientLib, ourJar), resolved.classpath());
        assertEquals("dev.unimute.boot.UnimuteEntry", resolved.mainClass());
        assertTrue(resolved.complete(), resolved.missingLibraries().toString());
    }

    @Test
    void rulesDropForeignOperatingSystemsAndNativesStayOutOfClasspath(@TempDir Path root) throws IOException {
        Path libraries = root.resolve("libraries");
        Path parentJar = touch(root, "versions/1.20.1/1.20.1.jar");
        touch(libraries, "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar");

        ObjectNode parent = version("1.20.1", "net.minecraft.client.main.Main");
        library(parent, "org.lwjgl:lwjgl:3.3.1", "org/lwjgl/lwjgl/3.3.1/lwjgl-3.3.1.jar");
        ObjectNode natives = parent.withArray("libraries").addObject();
        natives.put("name", "org.lwjgl:lwjgl:3.3.1:natives-windows");
        natives.putObject("natives").put("windows", "natives-windows");
        ObjectNode appleOnly = parent.withArray("libraries").addObject();
        appleOnly.put("name", "ca.weblite:java-objc-bridge:1.1");
        ArrayNode rules = appleOnly.putArray("rules");
        rules.addObject().put("action", "allow").putObject("os").put("name", "osx");
        appleOnly.putObject("downloads").putObject("artifact")
                .put("path", "ca/weblite/java-objc-bridge/1.1/java-objc-bridge-1.1.jar");

        VersionMerge.Resolution resolved = VersionMerge.resolve(parent, version("1.20.1-unimute",
                        "dev.unimute.boot.UnimuteEntry"), parentJar, List.of(libraries),
                VersionMerge.Os.windowsX64());

        assertEquals(2, resolved.classpath().size(), resolved.classpath().toString());
        assertEquals(parentJar, resolved.classpath().get(0));
        assertTrue(resolved.missingLibraries().isEmpty(), resolved.missingLibraries().toString());
    }

    @Test
    void missingLibraryIsNamedInsteadOfSilentlySkipped(@TempDir Path root) throws IOException {
        Path libraries = root.resolve("libraries");
        Path parentJar = touch(root, "versions/1.20.1/1.20.1.jar");
        ObjectNode parent = version("1.20.1", "net.minecraft.client.main.Main");
        library(parent, "com.example:absent:1.0", "com/example/absent/1.0/absent-1.0.jar");

        VersionMerge.Resolution resolved = VersionMerge.resolve(parent,
                version("1.20.1-unimute", "dev.unimute.boot.UnimuteEntry"), parentJar,
                List.of(libraries), VersionMerge.Os.windowsX64());

        assertEquals(List.of("com.example:absent:1.0"), resolved.missingLibraries());
        assertFalse(resolved.complete());
    }

    @Test
    void unboundPlaceholderIsReportedNotSubstitutedWithEmptyString(@TempDir Path root) throws IOException {
        Path parentJar = touch(root, "versions/1.20.1/1.20.1.jar");
        ObjectNode parent = version("1.20.1", "net.minecraft.client.main.Main");
        parent.withObject("/arguments").withArray("game").add("--feature").add("${no_such_key}");

        VersionMerge.Resolution resolved = VersionMerge.resolve(parent,
                version("1.20.1-unimute", "dev.unimute.boot.UnimuteEntry"), parentJar,
                List.of(root.resolve("libraries")), VersionMerge.Os.windowsX64());

        assertEquals(List.of("${no_such_key}"), resolved.unresolved());
    }

    @Test
    void auditNamesEveryGapOfAnIncompleteAlias(@TempDir Path root) throws IOException {
        Path parentJar = touch(root, "versions/1.20.1/1.20.1.jar");
        ObjectNode parent = version("1.20.1", "net.minecraft.client.main.Main");
        ObjectNode alias = MAPPER.createObjectNode();
        alias.put("id", "1.20.1-unimute");
        alias.put("mainClass", "net.minecraft.client.main.Main");
        alias.put("inheritsFrom", "1.20.1");
        alias.putArray("libraries");
        alias.putObject("arguments");

        AliasAudit.Report report = AliasAudit.audit(alias, parent, parentJar, List.of(root.resolve("libraries")));

        assertFalse(report.complete());
        assertEquals(2, report.gaps().size(), report.render());
        assertTrue(report.gaps().get(0).contains("mainClass 不是加载器的入口"), report.render());
        assertTrue(report.gaps().get(1).contains("unimute.bootstrap.main"), report.render());
    }

    @Test
    void auditRefusesAnAliasWithoutInheritanceInsteadOfPassingIt(@TempDir Path root) throws IOException {
        Path parentJar = touch(root, "versions/1.20.1/1.20.1.jar");
        ObjectNode alias = MAPPER.createObjectNode();
        alias.put("id", "1.20.1-unimute");
        alias.put("mainClass", "dev.unimute.boot.UnimuteEntry");

        BootRefusal refused = assertThrows(BootRefusal.class, () -> AliasAudit.audit(
                alias, version("1.20.1", "net.minecraft.client.main.Main"), parentJar,
                List.of(root.resolve("libraries"))));
        assertTrue(refused.getMessage().contains("inheritsFrom"), refused.getMessage());
    }

    @Test
    void quickplayArgumentsAreAppendedOnceAndRefusedWhenAlreadyPresent() {
        List<String> game = List.of("--username", "UnimuteDev");
        List<String> withQuickplay = VersionMerge.withQuickplaySingleplayer(game, "unimute-probe");
        assertEquals(List.of("--username", "UnimuteDev", "--quickPlaySingleplayer", "unimute-probe"),
                withQuickplay);

        assertThrows(BootRefusal.class,
                () -> VersionMerge.withQuickplaySingleplayer(withQuickplay, "another-world"));
    }

    @Test
    void bootstrapMainIsOnlyRecognisedWhenThePropertyIsCarried() {
        assertTrue(VersionMerge.carriesBootstrapMain(List.of(
                "-D" + dev.unimute.boot.UnimuteEntry.BOOTSTRAP_MAIN_PROPERTY + "=net.minecraft.client.main.Main")));
        assertFalse(VersionMerge.carriesBootstrapMain(List.of("-Xmx2G")));
        assertTrue(VersionMerge.entryIsOurs("dev.unimute.boot.UnimuteEntry"));
        assertFalse(VersionMerge.entryIsOurs("cpw.mods.bootstraplauncher.BootstrapLauncher"));
    }
}
