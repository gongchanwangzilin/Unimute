package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 契约冻结门禁：子 AI 不得靠修改契约测试、静态检查规则、决策 schema 或既有样本让自己的产出通过。
 *
 * <p>这里用内容哈希而不是 git 差异：哈希在任何环境都成立（子 AI 的 worktree、CI、无 git 的机器），
 * 也不会被 rebase/squash 抹掉。主 AI 若确需修改契约，必须先更新冻结清单，并伴随一份决策记录。
 */
class ContractIntegrityTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path MANIFEST = REPOSITORY_ROOT.resolve("contracts/frozen-files.json");

    /**
     * 覆盖率扫描范围：这些路径下的**任何**文件都必须登记在册，防止「删掉清单条目再改」。
     * src/test 不在此列——新增测试文件是子 AI 的合法产出，对既有测试的保护由哈希比对保证。
     */
    private static final List<String> COVERAGE_ROOTS = List.of("schema", "contracts/clauses.json", "contracts/verification-commands.json");

    @Test
    void frozenContractFilesAreUnmodified() throws IOException {
        JsonNode manifest = JsonSchemaLite.readJson(MANIFEST);
        List<String> problems = new ArrayList<>();
        for (JsonNode entry : manifest.get("files")) {
            String path = entry.get("path").asText();
            Path file = REPOSITORY_ROOT.resolve(path);
            if (!Files.isRegularFile(file)) {
                problems.add("冻结文件被删除: " + path);
                continue;
            }
            String actual = sha256(Files.readAllBytes(file));
            if (!actual.equals(entry.get("sha256").asText())) {
                problems.add("冻结文件被修改: " + path + "（期望 " + entry.get("sha256").asText() + "，实际 " + actual + "）");
            }
        }
        assertEquals(List.of(), problems, "契约冻结门禁失败：这些文件只能由主 AI 在决策记录下修改");
    }

    @Test
    void manifestCoversEveryProtectedFile() throws IOException {
        Set<String> frozen = frozenPaths();
        Set<String> problems = new LinkedHashSet<>();
        for (String protectedPath : COVERAGE_ROOTS) {
            Path root = REPOSITORY_ROOT.resolve(protectedPath);
            for (Path file : filesUnder(root)) {
                String relative = REPOSITORY_ROOT.relativize(file).toString().replace('\\', '/');
                if (!frozen.contains(relative)) {
                    problems.add("受保护路径下的文件未纳入冻结清单（可用删清单条目绕过门禁）: " + relative);
                }
            }
        }
        assertEquals(Set.of(), problems);
    }

    @Test
    void manifestIsNotEmptyAndWellFormed() throws IOException {
        JsonNode manifest = JsonSchemaLite.readJson(MANIFEST);
        assertTrue(manifest.get("files").size() >= 40, "冻结清单过小，覆盖不到第一轮契约资产");
        for (JsonNode entry : manifest.get("files")) {
            assertTrue(entry.get("sha256").asText().matches("[0-9a-f]{64}"), "清单条目哈希格式错误: " + entry);
        }
    }

    @Test
    void frozenManifestItselfIsNotListed() throws IOException {
        assertTrue(!frozenPaths().contains("contracts/frozen-files.json"), "清单不能冻结自己，否则无法更新");
    }

    private static Set<String> frozenPaths() throws IOException {
        Set<String> paths = new LinkedHashSet<>();
        for (JsonNode entry : JsonSchemaLite.readJson(MANIFEST).get("files")) {
            paths.add(entry.get("path").asText());
        }
        return paths;
    }

    private static List<Path> filesUnder(Path root) throws IOException {
        if (Files.isRegularFile(root)) {
            return List.of(root);
        }
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> !path.toString().contains("/build/"))
                    .filter(path -> path.toString().endsWith(".java")
                            || path.toString().endsWith(".json")
                            || path.toString().endsWith(".toml")
                            || path.toString().endsWith(".md"))
                    .sorted()
                    .toList();
        }
    }

    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("运行环境缺少 SHA-256", e);
        }
    }

    @Test
    void checklistV2ExtendsV1WithoutRewriting() throws IOException {
        JsonNode v1 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v1.json"));
        JsonNode v2 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v2.json"));
        JsonNode v1Items = v1.get("items");
        JsonNode v2Items = v2.get("items");
        assertTrue(v2Items.size() == v1Items.size() + 1, "v2 只能在 v1 之后追加一项");
        for (int index = 0; index < v1Items.size(); index++) {
            assertEquals(v1Items.get(index).get("id"), v2Items.get(index).get("id"), "v2 不得改动既有监测项编号");
            assertEquals(v1Items.get(index).get("title"), v2Items.get(index).get("title"), "v2 不得改写既有监测项标题");
        }
        assertEquals("M5", v2Items.get(v1Items.size()).get("id").asText(), "v2 的新增项必须是 M5");
    }
}
