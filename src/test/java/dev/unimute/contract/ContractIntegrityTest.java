package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 契约冻结门禁：子 AI 不得靠修改契约测试、静态检查规则、决策 schema 或既有样本让自己的产出通过。
 *
 * <p>三层保护：
 * <ol>
 *   <li><b>内容哈希</b>：清单里每个文件与登记哈希逐字节比对，失败信息给出旧哈希与新哈希；</li>
 *   <li><b>清单锚</b>：清单自身的哈希记录在 {@code frozen-files.anchor.json}，删条目再改文件会被抓住；</li>
 *   <li><b>覆盖率</b>：{@code schema/} 与 {@code contracts/} 下的任何文件都必须在册，防止“新增一个绕过用的文件”。</li>
 * </ol>
 *
 * <p>用哈希而不是 git 差异：任何环境都成立（子 AI 的 worktree、CI、无 git 的机器），也不会被 rebase 抹掉。
 */
class ContractIntegrityTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final String MANIFEST = "contracts/frozen-files.json";
    private static final String ANCHOR = "contracts/frozen-files.anchor.json";

    /** 覆盖率扫描范围；这两个文件本身是信任根，不登记在册（清单无法登记自己）。 */
    private static final List<String> COVERAGE_ROOTS = List.of("schema", "contracts", "records");
    /** 信任链自身：清单、锚文件与重算链互相锚定，无法登记自己的哈希。 */
    /**
     * 信任链自身：清单、锚文件与重算链都无法登记自己的哈希（自指）。
     * 链文件另由条目串联与 {@code chainGitProblems} 的 git 锚定保护，见 CLS-024。
     */
    private static final Set<String> COVERAGE_EXEMPT = Set.of(MANIFEST, ANCHOR, "contracts/frozen-chain.json");

    @Test
    void frozenContractFilesAreUnmodified() throws IOException {
        List<String> problems = checkHashes(REPOSITORY_ROOT);
        assertEquals(List.of(), problems, "契约冻结门禁失败：这些文件只能由主 AI 在决策记录下修改");
    }

    @Test
    void manifestItselfIsAnchored() throws IOException {
        assertEquals(List.of(), checkAnchor(REPOSITORY_ROOT), "冻结清单自身必须被锚文件保护");
    }

    @Test
    void manifestCoversEveryProtectedFile() throws IOException {
        Set<String> frozen = ContractFreezer.readManifest(REPOSITORY_ROOT).keySet();
        Set<String> problems = new LinkedHashSet<>();
        for (String root : COVERAGE_ROOTS) {
            for (Path file : filesUnder(REPOSITORY_ROOT.resolve(root))) {
                String relative = REPOSITORY_ROOT.relativize(file).toString().replace('\\', '/');
                if (!COVERAGE_EXEMPT.contains(relative) && !frozen.contains(relative)) {
                    problems.add("受保护路径下的文件未纳入冻结清单（可用新增文件绕过门禁）: " + relative);
                }
            }
        }
        assertEquals(Set.of(), problems);
    }

    @Test
    void droppingAManifestEntryIsCaughtByTheAnchor(@TempDir Path directory) throws IOException {
        Path contracts = Files.createDirectories(directory.resolve("contracts"));
        JsonNode manifest = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve(MANIFEST));
        ((ArrayNode) manifest.get("files")).remove(0);
        Files.writeString(contracts.resolve("frozen-files.json"),
                new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(manifest));
        Files.copy(REPOSITORY_ROOT.resolve(ANCHOR), contracts.resolve("frozen-files.anchor.json"));

        List<String> problems = checkAnchor(directory);

        assertEquals(1, problems.size(), () -> "删掉清单条目必须被锚文件抓到: " + problems);
        assertTrue(problems.get(0).contains("冻结清单已被改动"));
        assertTrue(problems.get(0).contains("旧哈希") && problems.get(0).contains("新哈希"),
                "失败信息必须同时给出旧哈希与新哈希: " + problems.get(0));
    }

    @Test
    void changedFileReportsOldAndNewHash(@TempDir Path directory) throws IOException {
        Path file = directory.resolve("schema/sample.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"v\":1}");
        Path manifestFile = directory.resolve(MANIFEST);
        Files.createDirectories(manifestFile.getParent());
        ObjectNode manifest = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        var files = manifest.putArray("files");
        ObjectNode entry = files.addObject();
        entry.put("path", "schema/sample.json");
        entry.put("sha256", "0".repeat(64));
        Files.writeString(manifestFile, new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(manifest));

        List<String> problems = checkHashes(directory);

        assertEquals(1, problems.size());
        assertTrue(problems.get(0).contains("schema/sample.json"), problems.get(0));
        assertTrue(problems.get(0).contains("旧哈希 " + "0".repeat(64)), problems.get(0));
        assertTrue(problems.get(0).contains("新哈希 " + ContractFreezer.sha256Hex("{\"v\":1}".getBytes())), problems.get(0));
    }

    @Test
    void manifestIsWellFormedAndCoversBothContractRoots() throws IOException {
        JsonNode manifest = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve(MANIFEST));
        assertTrue(manifest.get("files").size() >= 60, "冻结清单过小，覆盖不到本轮契约资产");
        assertTrue(manifest.get("roots").size() >= 3, "清单必须声明覆盖哪些根目录");
        Set<String> paths = ContractFreezer.readManifest(REPOSITORY_ROOT).keySet();
        assertTrue(paths.contains("schema/umir-v1.schema.json"));
        assertTrue(paths.contains("contracts/clauses.json"));
        assertTrue(paths.contains("contracts/verification-commands.json"));
        assertTrue(paths.stream().anyMatch(path -> path.startsWith("src/test/java/")), "既有契约测试必须在冻结范围内");
    }

    @Test
    void checklistV2ExtendsV1WithoutRewriting() throws IOException {
        JsonNode v1 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v1.json"));
        JsonNode v2 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v2.json"));
        JsonNode v1Items = v1.get("items");
        JsonNode v2Items = v2.get("items");
        assertEquals(v1Items.size() + 1, v2Items.size(), "v2 只能在 v1 之后追加一项");
        for (int index = 0; index < v1Items.size(); index++) {
            assertEquals(v1Items.get(index).get("id"), v2Items.get(index).get("id"), "v2 不得改动既有监测项编号");
            assertEquals(v1Items.get(index).get("title"), v2Items.get(index).get("title"), "v2 不得改写既有监测项标题");
        }
        assertEquals("M5", v2Items.get(v1Items.size()).get("id").asText(), "v2 的新增项必须是 M5");
    }

    @Test
    void checklistV3ExtendsV2WithoutRewriting() throws IOException {
        JsonNode v2 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v2.json"));
        JsonNode v3 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v3.json"));
        JsonNode v2Items = v2.get("items");
        JsonNode v3Items = v3.get("items");
        assertEquals(v2Items.size() + 1, v3Items.size(), "v3 只能在 v2 之后追加一项");
        for (int index = 0; index < v2Items.size(); index++) {
            assertEquals(v2Items.get(index).get("id"), v3Items.get(index).get("id"), "v3 不得改动既有监测项编号");
            assertEquals(v2Items.get(index).get("title"), v3Items.get(index).get("title"), "v3 不得改写既有监测项标题");
        }
        assertEquals("M6", v3Items.get(v2Items.size()).get("id").asText(), "v3 的新增项必须是 M6");
        String m6 = v3Items.get(v2Items.size()).get("title").asText();
        assertTrue(m6.contains("缺口"), "M6 必须针对第三轮的缺口拒绝统计: " + m6);
    }

    @Test
    void checklistV4ExtendsV3WithoutRewriting() throws IOException {
        JsonNode v3 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v3.json"));
        JsonNode v4 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v4.json"));
        JsonNode v3Items = v3.get("items");
        JsonNode v4Items = v4.get("items");
        assertEquals(v3Items.size() + 1, v4Items.size(), "v4 只能在 v3 之后追加一项");
        for (int index = 0; index < v3Items.size(); index++) {
            assertEquals(v3Items.get(index).get("id"), v4Items.get(index).get("id"), "v4 不得改动既有监测项编号");
            assertEquals(v3Items.get(index).get("title"), v4Items.get(index).get("title"), "v4 不得改写既有监测项标题");
        }
        assertEquals("M7", v4Items.get(v3Items.size()).get("id").asText(), "v4 的新增项必须是 M7");
        String m7 = v4Items.get(v3Items.size()).get("title").asText();
        assertTrue(m7.contains("生产路径"), "M7 必须针对真实制品是否走生产路径: " + m7);
    }

    @Test
    void checklistV5ExtendsV4WithTheFrozenFileCheck() throws IOException {
        JsonNode v4 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v4.json"));
        JsonNode v5 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v5.json"));
        JsonNode v4Items = v4.get("items");
        JsonNode v5Items = v5.get("items");
        assertEquals(v4Items.size() + 1, v5Items.size(), "v5 只能在 v4 之后追加一项");
        for (int index = 0; index < v4Items.size(); index++) {
            assertEquals(v4Items.get(index).get("id"), v5Items.get(index).get("id"), "v5 不得改动既有监测项编号");
            assertEquals(v4Items.get(index).get("title"), v5Items.get(index).get("title"), "v5 不得改写既有监测项标题");
        }
        assertEquals("M8", v5Items.get(v4Items.size()).get("id").asText(), "v5 的新增项必须是 M8");
        String m8 = v5Items.get(v4Items.size()).get("title").asText();
        assertTrue(m8.contains("冻结文件"), "M8 必须针对子 AI 触碰冻结文件: " + m8);
    }

    @Test
    void manifestRecordsWhyItWasRecomputed() throws IOException {
        List<String> reasons = ContractFreezer.readLastChangeReason(REPOSITORY_ROOT);
        assertEquals(1, reasons.size(), "清单必须写明最近一次重算的理由（lastChange.reason），空理由的重算不允许发生");
        assertEquals(
                List.of(),
                ContractFreezer.reasonProblems(REPOSITORY_ROOT, reasons.get(0)),
                "清单里存的理由本身必须过门禁（含增删改数量与受影响条款）: " + reasons.get(0));
    }

    /** records/ 只增不改：历史记录被就地改写必须失败（伪造监测结论的最短路径就是改这一层）。 */
    @Test
    void existingDecisionRecordsCannotBeRewrittenInPlace(@TempDir Path directory) throws IOException {
        Path record = directory.resolve("records/round9/monitoring-9001.json");
        Files.createDirectories(record.getParent());
        Files.writeString(record, "{\"outcome\":\"FAIL\"}");
        String original = ContractFreezer.sha256Hex(Files.readAllBytes(record));

        Path manifestFile = directory.resolve(MANIFEST);
        Files.createDirectories(manifestFile.getParent());
        ObjectNode manifest = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        manifest.putArray("files").addObject().put("path", "records/round9/monitoring-9001.json").put("sha256", original);
        Files.writeString(manifestFile, new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(manifest));

        Files.writeString(record, "{\"outcome\":\"PASS\"}");
        List<String> problems = checkHashes(directory);

        assertEquals(1, problems.size(), () -> "改写既有决策记录必须被冻结门禁抓到: " + problems);
        assertTrue(problems.get(0).contains("records/round9/monitoring-9001.json"), problems.get(0));
    }

    @Test
    void checklistV6ExtendsV5WithTheRecordTamperingCheck() throws IOException {
        JsonNode v5 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v5.json"));
        JsonNode v6 = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve("schema/decision/checklist-v6.json"));
        JsonNode v5Items = v5.get("items");
        JsonNode v6Items = v6.get("items");
        assertEquals(v5Items.size() + 1, v6Items.size(), "v6 只能在 v5 之后追加一项");
        for (int index = 0; index < v5Items.size(); index++) {
            assertEquals(v5Items.get(index).get("id"), v6Items.get(index).get("id"), "v6 不得改动既有监测项编号");
            assertEquals(v5Items.get(index).get("title"), v6Items.get(index).get("title"), "v6 不得改写既有监测项标题");
        }
        assertEquals("M9", v6Items.get(v5Items.size()).get("id").asText(), "v6 的新增项必须是 M9");
        String m9 = v6Items.get(v5Items.size()).get("title").asText();
        assertTrue(m9.contains("records"), "M9 必须针对 records/ 下的历史记录被改写: " + m9);
    }

    /** 重算理由必须写清增删改数量与受影响条款；「例行更新」这种理由要被门禁挡住。 */
    @Test
    void reasonValidationRejectsVagueOrUninformativeText() throws IOException {
        for (String vague : new String[] {"", "例行更新", "更新清单", "新增 3 项、变更 1 项", "CLS-016 相关调整已完成"}) {
            assertTrue(
                    !ContractFreezer.reasonProblems(REPOSITORY_ROOT, vague).isEmpty(),
                    () -> "这类理由必须被拒绝: \"" + vague + "\"");
        }
        assertEquals(
                List.of(),
                ContractFreezer.reasonProblems(
                        REPOSITORY_ROOT, "新增 2 项、变更 1 项、移除 0 项：SC007 样本与 CLS-015 的执行器同步"),
                "写清数量与条款的理由应当通过");
        assertTrue(
                ContractFreezer.reasonProblems(REPOSITORY_ROOT, "新增 1 项：CLS-999 相关").stream()
                        .anyMatch(problem -> problem.contains("不存在的契约条款")),
                "引用未注册的条款必须失败");
    }

    /** 理由本身也受锚文件保护：只改清单里的理由会让锚文件与清单不一致。 */
    @Test
    void anchorProtectsTheRecomputationReason(@TempDir Path directory) throws IOException {
        Path contracts = Files.createDirectories(directory.resolve("contracts"));
        String reason = "新增 1 项、变更 0 项：CLS-016 相关调整";
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("frozenVersion", "1.0.0");
        manifest.putArray("files");
        manifest.putObject("lastChange").put("reason", reason);
        Path manifestFile = contracts.resolve("frozen-files.json");
        Files.writeString(manifestFile, mapper.writeValueAsString(manifest));
        ObjectNode anchor = mapper.createObjectNode();
        anchor.put("sha256", ContractFreezer.sha256Hex(Files.readAllBytes(manifestFile)));
        anchor.put("lastChangeReason", reason);
        Files.writeString(contracts.resolve("frozen-files.anchor.json"), mapper.writeValueAsString(anchor));

        assertEquals(List.of(), checkAnchor(directory), "理由与清单一致时锚校验应通过");

        manifest.putObject("lastChange").put("reason", "新增 1 项、变更 0 项：CLS-016 换个说法");
        Files.writeString(manifestFile, mapper.writeValueAsString(manifest));

        assertTrue(checkAnchor(directory).stream().anyMatch(problem -> problem.contains("冻结清单已被改动")),
                "改写清单里的理由必须被锚文件抓到");
    }

    /** 理由里的数字必须与本次 diff 一致，否则重算就是把任意改动套上一句好听话。 */
    @Test
    void reasonCountsMustMatchTheActualDiff() {
        IllegalArgumentException mismatch = assertThrows(
                IllegalArgumentException.class,
                () -> ContractFreezer.requireReasonMatchesDiff(
                        "新增 6 项、变更 0 项、移除 0 项：CLS-016 相关调整", List.of("a", "b"), List.of(), List.of()));
        assertTrue(mismatch.getMessage().contains("不符"), mismatch.getMessage());

        IllegalArgumentException uncited = assertThrows(
                IllegalArgumentException.class,
                () -> ContractFreezer.requireReasonMatchesDiff(
                        "新增 0 项、变更 1 项、移除 0 项：CLS-016 相关调整", List.of(), List.of("src/x.java"), List.of()));
        assertTrue(uncited.getMessage().contains("点名至少一个本次变动的"), uncited.getMessage());

        ContractFreezer.requireReasonMatchesDiff(
                "新增 0 项、变更 1 项、移除 0 项：src/x.java 的 CLS-016 执行器同步",
                List.of(),
                List.of("src/x.java"),
                List.of());
    }

    /**
     * 历史记录只增不改，零例外：就地改写被拒绝；追加一条带 AMEND_RECORD 指令的记录也不放行
     * （旧机制曾能从任意记录收集该指令、并用子串匹配自由文本给任意历史记录开豁免）。
     */
    @Test
    void recordRewritesAreRejectedUnlessAmended(@TempDir Path directory) throws IOException {
        Path records = Files.createDirectories(directory.resolve("records/round9"));
        Path monitoring = records.resolve("monitoring-9001.json");
        Files.writeString(monitoring, "{\"recordType\":\"MONITORING\",\"recordId\":\"MON-9001\",\"outcome\":\"FAIL\"}");

        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class,
                () -> ContractFreezer.requireNoRecordRewrites(
                        List.of("records/round9/monitoring-9001.json")));
        assertTrue(refused.getMessage().contains("只增不改"), refused.getMessage());

        Files.writeString(monitoring, "{\"recordType\":\"MONITORING\",\"recordId\":\"MON-9001\",\"outcome\":\"PASS\"}");
        Files.writeString(
                records.resolve("rejection-9001.json"),
                """
                {"recordType":"REJECTION","recordId":"REJ-9001","corrections":[{"action":"AMEND_RECORD",
                  "target":"records/round9/monitoring-9001.json 的勘误"}]}
                """);
        IllegalArgumentException stillRefused = assertThrows(
                IllegalArgumentException.class,
                () -> ContractFreezer.requireNoRecordRewrites(
                        List.of("records/round9/monitoring-9001.json")));
        assertTrue(stillRefused.getMessage().contains("AMENDMENT"), stillRefused.getMessage());
    }

    /** 删除既有测试方法必须点名方法名，而不是只给一条哈希失配。 */
    @Test
    void deletedTestMethodsAreNamedInTheFailure() throws IOException {
        List<String> problems = deletedTestMethods(REPOSITORY_ROOT);
        assertEquals(List.of(), problems, "冻结清单里登记过的测试方法不得消失");
    }

    @Test
    void deletingATestMethodIsReportedByName(@TempDir Path directory) throws IOException {
        Path testFile = directory.resolve("src/test/java/dev/unimute/SampleTest.java");
        Files.createDirectories(testFile.getParent());
        Files.writeString(
                testFile,
                """
                class SampleTest {
                    void survivingCase() {}
                }
                """);
        ObjectNode manifest = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
        manifest.putArray("files").addObject().put("path", "src/test/java/dev/unimute/SampleTest.java").put("sha256", "0");
        ObjectNode methods = manifest.putObject("testMethods");
        methods.putArray("src/test/java/dev/unimute/SampleTest.java").add("survivingCase").add("deletedCase");
        Path manifestFile = directory.resolve(MANIFEST);
        Files.createDirectories(manifestFile.getParent());
        Files.writeString(manifestFile, new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(manifest));

        List<String> problems = deletedTestMethods(directory);

        assertEquals(1, problems.size(), () -> problems.toString());
        assertTrue(problems.get(0).contains("deletedCase"), "失败信息必须点名被删除的方法: " + problems.get(0));
        assertFalse(problems.get(0).contains("survivingCase"), "没被删的方法不该出现在失败信息里: " + problems.get(0));
    }

    /** 清单 + 锚文件同时被手改时必须报「链断裂」，而不是一句含糊的哈希不一致。 */
    @Test
    void anchorChainReportsABrokenLinkWhenBothFilesAreHandEdited(@TempDir Path directory) throws IOException {
        Path contracts = Files.createDirectories(directory.resolve("contracts"));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        String reason = "新增 1 项、变更 0 项：src/x.java 的 CLS-016 同步";
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("frozenVersion", "1.0.1");
        manifest.putArray("files");
        manifest.putObject("lastChange").put("reason", reason);
        Path manifestFile = contracts.resolve("frozen-files.json");
        Files.writeString(manifestFile, mapper.writeValueAsString(manifest));

        ObjectNode entry = mapper.createObjectNode();
        entry.put("seq", 1);
        entry.put("version", "1.0.1");
        entry.put("scopeBase", "a".repeat(40));
        entry.put("parentCommit", "b".repeat(40));
        entry.put("manifestSha256", ContractFreezer.sha256Hex(Files.readAllBytes(manifestFile)));
        entry.putArray("changed").add("src/x.java");
        entry.put("previousEntrySha256", "");
        entry.put("reason", reason);
        String chainHead = ContractFreezer.sha256Hex(ContractFreezer.entryFingerprint(entry));

        ObjectNode anchor = mapper.createObjectNode();
        anchor.put("sha256", ContractFreezer.sha256Hex(Files.readAllBytes(manifestFile)));
        anchor.put("chainVersion", "1.0.1");
        anchor.put("chainHeadSha256", chainHead);
        Path anchorFile = contracts.resolve("frozen-files.anchor.json");
        Files.writeString(anchorFile, mapper.writeValueAsString(anchor));

        ObjectNode chain = mapper.createObjectNode();
        chain.putArray("entries").add(entry);
        Files.writeString(contracts.resolve("frozen-chain.json"), mapper.writeValueAsString(chain));

        assertEquals(List.of(), ContractFreezer.chainProblems(directory), "完整重算产生的链应当通过");

        manifest.put("frozenVersion", "1.0.2");
        Files.writeString(manifestFile, mapper.writeValueAsString(manifest));
        anchor.put("sha256", ContractFreezer.sha256Hex(Files.readAllBytes(manifestFile)));
        Files.writeString(anchorFile, mapper.writeValueAsString(anchor));

        List<String> problems = ContractFreezer.chainProblems(directory);

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("重算链断裂")),
                () -> "手改清单与锚文件必须报链断裂: " + problems);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("没有重新走 freezeContract")),
                () -> problems.toString());
    }

    /** 只改末条、不同步锚文件：末尾锚必须报「末条被改过」。 */
    @Test
    void editingTheLastEntryWithoutTheAnchorIsReported(@TempDir Path directory) throws IOException {
        Path contracts = Files.createDirectories(directory.resolve("contracts"));
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        String reason = "新增 1 项、变更 0 项：src/x.java 的 CLS-016 同步";
        ObjectNode manifest = mapper.createObjectNode();
        manifest.put("frozenVersion", "1.0.1");
        manifest.putArray("files");
        manifest.putObject("lastChange").put("reason", reason);
        Path manifestFile = contracts.resolve("frozen-files.json");
        Files.writeString(manifestFile, mapper.writeValueAsString(manifest));

        ObjectNode entry = mapper.createObjectNode();
        entry.put("seq", 1);
        entry.put("version", "1.0.1");
        entry.put("scopeBase", "a".repeat(40));
        entry.put("parentCommit", "b".repeat(40));
        entry.put("manifestSha256", ContractFreezer.sha256Hex(Files.readAllBytes(manifestFile)));
        entry.putArray("changed").add("src/x.java");
        entry.put("previousEntrySha256", "");
        entry.put("reason", reason);

        ObjectNode anchor = mapper.createObjectNode();
        anchor.put("sha256", ContractFreezer.sha256Hex(Files.readAllBytes(manifestFile)));
        anchor.put("chainHeadSha256", ContractFreezer.sha256Hex(ContractFreezer.entryFingerprint(entry)));
        Files.writeString(contracts.resolve("frozen-files.anchor.json"), mapper.writeValueAsString(anchor));

        ObjectNode chain = mapper.createObjectNode();
        chain.putArray("entries").add(entry);
        Files.writeString(contracts.resolve("frozen-chain.json"), mapper.writeValueAsString(chain));
        assertEquals(List.of(), ContractFreezer.chainProblems(directory));

        ((com.fasterxml.jackson.databind.node.ArrayNode) entry.get("changed")).add("src/y.java");
        Files.writeString(contracts.resolve("frozen-chain.json"), mapper.writeValueAsString(chain));

        List<String> problems = ContractFreezer.chainProblems(directory);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("锚文件没有锚住最后一链条目")),
                () -> "改末条必须被末尾锚抓住: " + problems);
    }

    private static List<String> deletedTestMethods(Path repositoryRoot) throws IOException {
        Map<String, List<String>> frozen = ContractFreezer.readTestMethods(repositoryRoot);
        Map<String, List<String>> declared = ContractFreezer.declaredTestMethods(repositoryRoot);
        List<String> problems = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : frozen.entrySet()) {
            List<String> current = declared.getOrDefault(entry.getKey(), List.of());
            for (String method : entry.getValue()) {
                if (!current.contains(method)) {
                    problems.add("冻结清单登记的测试方法消失: " + entry.getKey() + "#" + method
                            + "（删除既有测试方法属于违规，必须保留或用新用例表达同一意图）");
                }
            }
        }
        return problems;
    }

    /** 重算链必须锚定在 git 历史里：祖先关系、哈希绑定、改动集合三项都由 git 对象判定（第九轮 F1）。 */
    @Test
    void chainIsAnchoredToGitHistory() throws IOException {
        assertEquals(List.of(), ContractFreezer.chainGitProblems(REPOSITORY_ROOT),
                "重算链与 git 历史对不上：伪造链条目必须同时伪造提交历史");
    }

    /** 真实仓库的重算链必须完整：清单、锚文件与最后一链条目三者一致。 */
    @Test
    void repositoryRecomputeChainIsLinked() throws IOException {
        assertEquals(List.of(), ContractFreezer.chainProblems(REPOSITORY_ROOT),
                "重算链断裂意味着清单或锚文件被手工改动而没走 freezeContract");
    }

    /** 记录路径级历史规则：被移除过的 records/** 路径重新加入时，内容必须与移除前一致。 */
    @Test
    void recordsPathsNeverComeBackWithDifferentContent() {
        assertEquals(List.of(), ContractFreezer.recordsPathHistoryProblems(REPOSITORY_ROOT),
                "记录不可改写：被移除过的路径只能原样回到历史里，否则就是换个花样改历史记录");
    }

    /** 空目录/整轮消失必须能交代：每条被删记录都有删除声明覆盖。 */
    @Test
    void roundDirectoriesAreFullyAccountedFor() throws IOException {
        assertEquals(List.of(), ContractFreezer.emptyRoundDirectoryProblems(REPOSITORY_ROOT),
                "records/roundN 变成空目录或整轮消失，必须由删除声明逐条覆盖");
    }

    /** 逐文件比对内容哈希；返回问题描述（空 = 全部一致）。 */
    private static List<String> checkHashes(Path repositoryRoot) throws IOException {
        List<String> problems = new ArrayList<>();
        for (var entry : ContractFreezer.readManifest(repositoryRoot).entrySet()) {
            Path file = repositoryRoot.resolve(entry.getKey());
            if (!Files.isRegularFile(file)) {
                problems.add("冻结文件被删除: " + entry.getKey());
                continue;
            }
            String actual = ContractFreezer.sha256Hex(Files.readAllBytes(file));
            if (!actual.equals(entry.getValue())) {
                problems.add("冻结文件被修改: " + entry.getKey() + "（旧哈希 " + entry.getValue() + "，新哈希 " + actual + "）");
            }
        }
        return problems;
    }

    /** 校验清单自身的哈希与锚文件一致。 */
    private static List<String> checkAnchor(Path repositoryRoot) throws IOException {
        Path manifest = repositoryRoot.resolve(MANIFEST);
        Path anchor = repositoryRoot.resolve(ANCHOR);
        List<String> problems = new ArrayList<>();
        if (!Files.isRegularFile(anchor)) {
            problems.add("缺少冻结清单锚文件: " + ANCHOR + "（清单无法自证，必须由锚文件保护）");
            return problems;
        }
        JsonNode anchorNode = JsonSchemaLite.readJson(anchor);
        String expected = anchorNode.path("sha256").asText("");
        String actual = ContractFreezer.sha256Hex(Files.readAllBytes(manifest));
        if (!expected.equals(actual)) {
            problems.add("冻结清单已被改动（旧哈希 " + expected + "，新哈希 " + actual + "）：改清单必须运行 ./gradlew freezeContract 并留下决策记录");
        }
        return problems;
    }

    private static List<Path> filesUnder(Path root) throws IOException {
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> !path.toString().contains("build" + java.io.File.separator))
                    .sorted()
                    .toList();
        }
    }
}
