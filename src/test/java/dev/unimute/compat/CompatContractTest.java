package dev.unimute.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 版本契约的判据：
 *
 * <ul>
 *   <li>仓库里这份 `contracts/compat.json` 与当前树一致（不一致 = 有人改了定义没重算，CI 就红）；</li>
 *   <li>**改任意一项的内容而不 bump 版本 → 必须报 drift**（用临时树验证机制本身，不依赖仓库当前状态）；</li>
 *   <li>{@code --fields} 给出的五项就是启动器 `--version` 要读的字段名。</li>
 * </ul>
 */
class CompatContractTest {

    private static final Path REPO_ROOT = Path.of("").toAbsolutePath();

    @Test
    void checkedInManifestMatchesTheTree() throws IOException {
        List<String> problems = CompatContract.verify(REPO_ROOT);
        assertTrue(problems.isEmpty(), "contracts/compat.json 与当前树不一致：" + problems);
    }

    @Test
    void changingACoveredFileWithoutBumpingTheVersionIsDrift(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("thing.txt"), "one\n", StandardCharsets.UTF_8);
        List<String> sources = List.of("thing.txt");
        CompatContract.Item item = new CompatContract.Item(
                "loader", "1", sources, CompatContract.digest(root, sources));
        assertTrue(CompatContract.verifyItems(List.of(item), root).isEmpty(), "初始状态必须一致");

        Files.writeString(root.resolve("thing.txt"), "two\n", StandardCharsets.UTF_8);
        List<String> problems = CompatContract.verifyItems(List.of(item), root);
        assertFalse(problems.isEmpty(), "改了被覆盖文件的内容而不 bump 版本，必须报 drift");
        assertTrue(problems.get(0).contains("drift id=loader"), problems.toString());
    }

    @Test
    void writeRecomputesDigestsAndRestoresConsistency(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("build.gradle"), "version = '2.3.4'\n", StandardCharsets.UTF_8);
        Files.createDirectories(root.resolve("contracts"));
        String sources = "[\"build.gradle\"]";
        Files.writeString(root.resolve("contracts/compat.json"), """
                {
                  "schema": "unimute-compat/1",
                  "note": "",
                  "items": [
                    { "id": "loader", "version": "0.0.0", "sources": %s, "sha256": "deadbeef" },
                    { "id": "umir", "version": "1.0.0", "sources": [], "sha256": "%s" },
                    { "id": "cli", "version": "1", "sources": [], "sha256": "%s" },
                    { "id": "exitCodes", "version": "1", "sources": [], "sha256": "%s" },
                    { "id": "tsvColumns", "version": "1", "sources": [], "sha256": "%s" }
                  ]
                }
                """.formatted(sources,
                CompatContract.digest(root, List.of()),
                CompatContract.digest(root, List.of()),
                CompatContract.digest(root, List.of()),
                CompatContract.digest(root, List.of())), StandardCharsets.UTF_8);

        List<String> before = CompatContract.verify(root);
        assertEquals(1, before.size(), "只有 loader 那一项不一致：" + before);
        assertTrue(before.get(0).contains("id=loader"), before.toString());

        CompatContract.write(root);
        assertTrue(CompatContract.verify(root).isEmpty(), "重算后必须一致");
        assertEquals("2.3.4", CompatContract.load(root).get(0).version(), "write 必须把可推导的版本也重取");
    }

    @Test
    void fieldsAreTheNamesTheLauncherVersionFlagReads() throws IOException {
        List<CompatContract.Item> items = CompatContract.load(REPO_ROOT);
        assertEquals(CompatContract.IDS, items.stream().map(CompatContract.Item::id).toList());
        assertEquals("0.1.0-beta1", items.get(0).version(), "loader 版本应等于 build.gradle 的 version");
    }
}
