package dev.unimute.host.arbitration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 移出目录：只移不删、清单可恢复、嵌套件只做本次禁用、越界拒绝、字节不符拒绝。
 *
 * <p>用户红线：**不许删除任何文件**，**不许碰 {@code D:/Minecraft/profiles/**}**。
 * 这两条都在这里配了真对照，不是只写在注释里。
 */
class DisabledModsTest {

    @TempDir
    Path temp;

    private static final Instant NOW = Instant.parse("2026-12-01T03:04:05Z");

    private Path modsRoot() throws IOException {
        Path root = temp.resolve("mods");
        Files.createDirectories(root);
        return root;
    }

    private Path writeJar(Path root, String name, String body) throws IOException {
        Path jar = root.resolve(name);
        Files.writeString(jar, body, StandardCharsets.UTF_8);
        return jar;
    }

    @Test
    void movesJarIntoStampedDirectoryAndWritesRestorableManifest() throws IOException {
        Path root = modsRoot();
        Path jar = writeJar(root, "embeddium.jar", "bytes-of-embeddium");
        String sha = DisabledMods.sha256Of(jar);

        DisabledMods.Outcome outcome = DisabledMods.disable(
                root, List.of(new DisabledMods.Request("embeddium.jar", sha, "FAMILY_EXCLUSIVE/a")), NOW);

        assertEquals(1, outcome.movedCount());
        assertFalse(Files.exists(jar), "原文件必须被移走");
        assertTrue(outcome.directory().isPresent());
        assertEquals("20261201-030405", outcome.directory().get().getFileName().toString());
        Path manifest = outcome.manifest().orElseThrow();
        String json = Files.readString(manifest, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"originalPath\""), "清单要留下原路径，恢复才有依据：" + json);
        assertTrue(json.contains("\"sha256\""), "清单要留 sha256，恢复后能核对字节");
        assertTrue(json.contains("FAMILY_EXCLUSIVE/a"), "清单要写清为什么移它：" + json);
        assertTrue(outcome.summaryLine().contains("skipped=0 reasons:none"), "0 条跳过要自己说 0：" + outcome.summaryLine());

        int restored = DisabledMods.restore(manifest);
        assertEquals(1, restored);
        assertTrue(Files.isRegularFile(jar), "恢复后文件必须回到原位");
        assertEquals(sha, DisabledMods.sha256Of(jar), "恢复后的字节必须与清单一致");
    }

    @Test
    void nestedArtifactIsLoadTimeOnlyAndSaysSo() throws IOException {
        Path root = modsRoot();
        String nested = "create.jar!/META-INF/jarjar/ponder.jar";

        DisabledMods.Outcome outcome = DisabledMods.disable(
                root, List.of(new DisabledMods.Request(nested, "a".repeat(64), "FAMILY_EXCLUSIVE/a")), NOW);

        assertEquals(0, outcome.movedCount(), "嵌套件不是文件，移不动");
        assertEquals(1, outcome.skipped().size());
        assertEquals(DisabledMods.CODE_NESTED_LOAD_TIME_ONLY, outcome.skipped().get(0).disposition());
        assertTrue(outcome.directory().isEmpty(), "一件都没动就不许建空目录");
        assertTrue(outcome.summaryLine().contains(DisabledMods.CODE_NESTED_LOAD_TIME_ONLY), outcome.summaryLine());
    }

    @Test
    void pathOutsideModsRootIsRefused() throws IOException {
        Path root = modsRoot();
        Files.writeString(temp.resolve("outside.jar"), "outside", StandardCharsets.UTF_8);

        DisabledMods.Outcome outcome = DisabledMods.disable(
                root, List.of(new DisabledMods.Request("../outside.jar", "b".repeat(64), "reason")), NOW);

        assertEquals(0, outcome.movedCount());
        assertEquals(DisabledMods.CODE_PATH_OUTSIDE_MODS, outcome.skipped().get(0).disposition());
        assertTrue(Files.isRegularFile(temp.resolve("outside.jar")), "越界的文件一个字节都不许动");
    }

    @Test
    void forbiddenRootIsRefusedEvenWhenInsideModsRoot() throws IOException {
        Path root = temp.resolve("D-drive-sim");
        Path guarded = root.resolve("profiles").resolve("mods");
        Files.createDirectories(guarded);
        Path jar = guarded.resolve("keep.jar");
        Files.writeString(jar, "user profile mod", StandardCharsets.UTF_8);

        String previous = System.setProperty("unimute.forbiddenRoots", guarded.toAbsolutePath().toString());
        try {
            DisabledMods.Outcome outcome = DisabledMods.disable(
                    guarded, List.of(new DisabledMods.Request("keep.jar", DisabledMods.sha256Of(jar), "reason")), NOW);

            assertEquals(0, outcome.movedCount());
            assertEquals(DisabledMods.CODE_FORBIDDEN_ROOT, outcome.skipped().get(0).disposition());
            assertTrue(Files.isRegularFile(jar), "用户的存档目录一字节不许读写");
        } finally {
            if (previous == null) {
                System.clearProperty("unimute.forbiddenRoots");
            } else {
                System.setProperty("unimute.forbiddenRoots", previous);
            }
        }
    }

    @Test
    void shaMismatchSkipsInsteadOfMovingTheWrongBytes() throws IOException {
        Path root = modsRoot();
        Path jar = writeJar(root, "sodium.jar", "different bytes than detected");

        DisabledMods.Outcome outcome = DisabledMods.disable(
                root, List.of(new DisabledMods.Request("sodium.jar", "c".repeat(64), "reason")), NOW);

        assertEquals(0, outcome.movedCount());
        assertEquals(DisabledMods.CODE_SHA_MISMATCH, outcome.skipped().get(0).disposition());
        assertTrue(Files.isRegularFile(jar));
        assertEquals("different bytes than detected", Files.readString(jar));
    }

    @Test
    void absentFileIsSkippedNotInvented() throws IOException {
        Path root = modsRoot();

        DisabledMods.Outcome outcome = DisabledMods.disable(
                root, List.of(new DisabledMods.Request("ghost.jar", "d".repeat(64), "reason")), NOW);

        assertEquals(DisabledMods.CODE_FILE_ABSENT, outcome.skipped().get(0).disposition());
        assertFalse(Files.exists(root.resolve(DisabledMods.DISABLED_DIR)), "没有移动就不建目录");
    }

    @Test
    void sameNameTwiceDoesNotOverwrite() throws IOException {
        Path root = modsRoot();
        Path jar = writeJar(root, "dup.jar", "first");
        String sha = DisabledMods.sha256Of(jar);
        DisabledMods.Outcome first = DisabledMods.disable(
                root, List.of(new DisabledMods.Request("dup.jar", sha, "reason")), NOW);
        Files.writeString(jar, "second");
        String secondSha = DisabledMods.sha256Of(jar);

        DisabledMods.Outcome second = DisabledMods.disable(
                root, List.of(new DisabledMods.Request("dup.jar", secondSha, "reason")), NOW);

        assertEquals(first.directory().orElseThrow(), second.directory().orElseThrow());
        List<String> names = Arrays.stream(second.directory().orElseThrow().toFile().list())
                .sorted()
                .toList();
        assertEquals(List.of("1-dup.jar", "dup.jar", "manifest.json"), names, "重名加序号，绝不覆盖（覆盖就是删除）");
    }

    @Test
    void latestManifestPointsAtNewestDirectory() throws IOException {
        Path root = modsRoot();
        Path jar = writeJar(root, "a.jar", "a");
        DisabledMods.disable(root, List.of(new DisabledMods.Request("a.jar", DisabledMods.sha256Of(jar), "r")), NOW);
        Path jar2 = writeJar(root, "b.jar", "b");
        DisabledMods.Outcome later = DisabledMods.disable(
                root, List.of(new DisabledMods.Request("b.jar", DisabledMods.sha256Of(jar2), "r")),
                Instant.parse("2026-12-02T00:00:00Z"));

        assertEquals(later.manifest(), DisabledMods.latestManifest(root));
    }
}
