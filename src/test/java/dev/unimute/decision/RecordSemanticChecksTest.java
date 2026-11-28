package dev.unimute.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 第二代语义校验的可解析证据：每一项检查都既要证明“该通过时通过”，也要证明“该拒绝时拒绝”。
 *
 * <p>负向样本按单缺陷构造，因此断言的是问题条数与问题内容——如果检查失效，条数会变成 0；
 * 如果检查口径过宽，正向样本目录会报错。两种失败都能被看见。
 */
class RecordSemanticChecksTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path VALID_RECORDS = REPOSITORY_ROOT.resolve("src/test/resources/records/m6-valid");
    private static final Path INVALID_RECORDS = REPOSITORY_ROOT.resolve("src/test/resources/records/m6-invalid");

    private static List<String> problemsOf(Path recordFile) throws IOException {
        return DecisionRecordValidator.validate(recordFile).problems();
    }

    private static List<String> problemsOf(Path directory, String fileName) throws IOException {
        for (DecisionRecordValidator.Result result : DecisionRecordValidator.validateDirectory(directory)) {
            if (result.file().getFileName().toString().equals(fileName)) {
                return result.problems();
            }
        }
        throw new AssertionError("目录 " + directory + " 中没有记录 " + fileName);
    }

    private static JsonNode read(String fileName) throws IOException {
        return JsonSchemaLite.readJson(VALID_RECORDS.resolve(fileName));
    }

    @Test
    void validM6RecordsPass() throws IOException {
        List<DecisionRecordValidator.Result> results = DecisionRecordValidator.validateDirectory(VALID_RECORDS);
        assertEquals(3, results.size(), "三类记录各需一个正向样本");
        for (DecisionRecordValidator.Result result : results) {
            assertTrue(result.isValid(), () -> "正向样本不应报错: " + result);
        }
    }

    /** 正向样本必须真的经过这五条检查，否则“通过”只是没有东西可查。 */
    @Test
    void validFixturesExerciseEveryCheck() throws IOException {
        JsonNode rejection = read("rejection-0001.json");
        assertEquals(2, rejection.get("corrections").size(), "正向拒绝样本的每条修正指令都必须带具体锚点");
        for (JsonNode correction : rejection.get("corrections")) {
            assertTrue(
                    DecisionRecordValidator.hasConcreteAnchor(correction.path("target").asText()),
                    () -> "正向样本的 target 应含具体锚点: " + correction.path("target").asText());
        }

        JsonNode regeneration = read("regeneration-0001.json");
        assertEquals(3, regeneration.get("passedInventory").size(), "三种证据引用形态（全限定类名 / 简单类名 / 路径）各一项");
        assertEquals(2, regeneration.get("carryOver").get("files").size(), "交接文件必须真的存在才可核对");

        JsonNode monitoring = read("monitoring-0001.json");
        List<String> reviewed = new ArrayList<>();
        monitoring.get("artifactsReviewed").forEach(artifact -> reviewed.add(artifact.asText()));
        JsonNode violations = monitoring.get("items").get(2).get("violations");
        assertEquals(1, violations.size());
        assertTrue(
                reviewed.contains(violations.get(0).path("artifactRef").asText()),
                () -> "正向监测样本的违规引用应来自已评审产出: " + reviewed);
    }

    @Test
    void correctionTargetMustCarryConcreteAnchor() throws IOException {
        List<String> problems = problemsOf(INVALID_RECORDS, "rejection-vague-target.json");
        assertEquals(1, problems.size(), () -> "空泛修正指令应只命中一条问题: " + problems);
        String problem = problems.get(0);
        assertTrue(problem.contains("修正指令的 target 缺少具体锚点"), problem);
        assertTrue(problem.contains("修一下转换器"), () -> "问题必须点名被拒的那条空泛指令: " + problem);

        assertFalse(
                problemsOf(VALID_RECORDS, "rejection-0001.json").stream()
                        .anyMatch(candidate -> candidate.contains("target 缺少具体锚点")),
                "带锚点的修正指令不应被判为空泛");
    }

    @Test
    void carryOverFilesMustExistInRepository() throws IOException {
        List<String> problems = problemsOf(INVALID_RECORDS, "regeneration-missing-carryover-file.json");
        assertEquals(1, problems.size(), () -> "交接了不存在的文件应只命中一条问题: " + problems);
        String problem = problems.get(0);
        assertTrue(problem.contains("carryOver.files"), problem);
        assertTrue(problem.contains("RecordReferenceResolver.java.bak"), () -> "问题必须点名不存在的文件: " + problem);

        assertEquals(List.of(), problemsOf(VALID_RECORDS, "regeneration-0001.json"), "真实存在的交接文件不应报错");
    }

    @Test
    void passedInventoryEvidenceMustResolve() throws IOException {
        List<String> missingMethod = problemsOf(INVALID_RECORDS, "regeneration-unresolvable-evidence.json");
        assertEquals(1, missingMethod.size(), () -> "解析不到的方法引用应只命中一条问题: " + missingMethod);
        assertTrue(missingMethod.get(0).contains("passedInventory 第 2 项的 evidenceRef 无法核对"), missingMethod.get(0));
        assertTrue(
                missingMethod.get(0).contains("DecisionRecordSchemaTest#noSuchTestMethodIsDeclared"),
                missingMethod.get(0));
        assertTrue(missingMethod.get(0).contains("中不存在方法 noSuchTestMethodIsDeclared"), missingMethod.get(0));

        List<String> missingPath = problemsOf(INVALID_RECORDS, "regeneration-nonexistent-evidence-path.json");
        assertEquals(1, missingPath.size(), () -> "解析不到的路径引用应只命中一条问题: " + missingPath);
        assertTrue(missingPath.get(0).contains("passedInventory 第 1 项的 evidenceRef 无法核对"), missingPath.get(0));
        assertTrue(missingPath.get(0).contains("GhostRecordTest.java"), missingPath.get(0));
        assertTrue(missingPath.get(0).contains("仓库中不存在该路径"), missingPath.get(0));

        assertEquals(
                List.of(),
                problemsOf(VALID_RECORDS, "regeneration-0001.json"),
                "全限定类名 / 简单类名 / 仓库路径三种可解析引用都不应报错");
    }

    @Test
    void passedInventoryEvidenceRejectsUnknownClass() throws IOException {
        Path directory = REPOSITORY_ROOT.resolve("build/tmp/m6-semantic-checks");
        java.nio.file.Files.createDirectories(directory);
        java.nio.file.Files.copy(
                INVALID_RECORDS.resolve("rejection-vague-target.json"),
                directory.resolve("rejection-9301.json"),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        JsonNode record = JsonSchemaLite.readJson(INVALID_RECORDS.resolve("regeneration-unresolvable-evidence.json"));
        ((com.fasterxml.jackson.databind.node.ObjectNode) record.get("passedInventory").get(1))
                .put("evidenceRef", "dev.unimute.decision.NoSuchRecordTest#someMethod");
        Path temporary = directory.resolve("regeneration-unverifiable-class.json");
        new com.fasterxml.jackson.databind.ObjectMapper().writeValue(temporary.toFile(), record);

        List<String> problems = problemsOf(temporary);
        assertEquals(1, problems.size(), () -> "不存在的类应只命中一条问题: " + problems);
        assertTrue(problems.get(0).contains("找不到类 dev.unimute.decision.NoSuchRecordTest"), problems.get(0));
    }

    /** 源码里存在但当前 classpath 上没有的类无法反射核对：按默认拒绝报问题，不猜。 */
    @Test
    void methodReferenceRequiresLoadableClass() throws IOException {
        Path pseudoRepository = REPOSITORY_ROOT.resolve("build/tmp/m6-resolver-repo");
        Path source = pseudoRepository.resolve("src/test/java/fake/NotCompiledTest.java");
        java.nio.file.Files.createDirectories(source.getParent());
        java.nio.file.Files.writeString(
                source, "package fake;\n\nclass NotCompiledTest {\n    void declaredButNotCompiled() {}\n}\n");

        RecordReferenceResolver.Resolution notLoadable =
                RecordReferenceResolver.resolveEvidence(pseudoRepository, "fake.NotCompiledTest#declaredButNotCompiled");
        assertFalse(notLoadable.resolved(), notLoadable::detail);
        assertTrue(notLoadable.detail().contains("不在当前 classpath 上"), notLoadable.detail());

        RecordReferenceResolver.Resolution loadable =
                RecordReferenceResolver.resolveEvidence(REPOSITORY_ROOT, "DecisionRecordSchemaTest#schemaIsNotVacuous");
        assertTrue(loadable.resolved(), loadable::detail);

        RecordReferenceResolver.Resolution missingMethod =
                RecordReferenceResolver.resolveEvidence(REPOSITORY_ROOT, "DecisionRecordSchemaTest#notDeclaredAnywhere");
        assertFalse(missingMethod.resolved(), missingMethod::detail);
        assertTrue(missingMethod.detail().contains("中不存在方法 notDeclaredAnywhere"), missingMethod.detail());
    }

    @Test
    void newSubagentIdMustBeUniqueWithinRecordDirectory() throws IOException {
        List<String> first = problemsOf(INVALID_RECORDS, "regeneration-duplicate-subagent-a.json");
        List<String> second = problemsOf(INVALID_RECORDS, "regeneration-duplicate-subagent-b.json");
        assertEquals(1, first.size(), () -> "重复的 newSubagent.id 应只命中一条问题: " + first);
        assertEquals(1, second.size(), () -> "重复的 newSubagent.id 应只命中一条问题: " + second);
        assertTrue(first.get(0).contains("newSubagent.id 在同一记录目录内重复"), first.get(0));
        assertTrue(first.get(0).contains("subagent-6-m6-duplicate"), first.get(0));
        assertTrue(
                first.get(0).contains("regeneration-duplicate-subagent-b.json"),
                () -> "问题必须点名占用同一 id 的另一条记录: " + first.get(0));
        assertTrue(second.get(0).contains("regeneration-duplicate-subagent-a.json"), second.get(0));

        List<String> valid = problemsOf(VALID_RECORDS, "regeneration-0001.json");
        assertFalse(
                valid.stream().anyMatch(problem -> problem.contains("newSubagent.id 在同一记录目录内重复")),
                () -> "同一目录内唯一的 newSubagent.id 不应报错: " + valid);
    }

    @Test
    void monitoringViolationsMustCiteReviewedArtifact() throws IOException {
        List<String> problems = problemsOf(INVALID_RECORDS, "monitoring-unreviewed-artifact.json");
        assertEquals(1, problems.size(), () -> "引用未评审产出应只命中一条问题: " + problems);
        String problem = problems.get(0);
        assertTrue(problem.contains("未评审的产出"), problem);
        assertTrue(problem.contains("subagent-9/never-reviewed-output"), problem);
        assertTrue(problem.contains("artifactsReviewed"), problem);

        assertEquals(List.of(), problemsOf(VALID_RECORDS, "monitoring-0001.json"), "引用已评审产出不应报错");
    }

    /** 伪造的符号锚点必须被抓住：正则只能证明"像锚点"，这里要求锚点指向真方法（CLS-010）。 */
    @Test
    void correctionTargetMustResolveToARealSymbol() throws IOException {
        JsonNode mutated = read("rejection-0001.json");
        ObjectNode corrections = (ObjectNode) mutated.get("corrections").get(0);
        corrections.put(
                "target",
                "FabricConverter.convertDependencySection 字符串数组改判为 LOADER_DEFECT/UNMAPPED_DECLARATIONS");
        Path temporary = REPOSITORY_ROOT.resolve("build/tmp/fake-symbol-rejection.json");
        Files.createDirectories(temporary.getParent());
        new ObjectMapper().writeValue(temporary.toFile(), mutated);

        List<String> problems = DecisionRecordValidator.validate(temporary).problems();

        assertEquals(1, problems.size(), () -> "伪造符号应只命中一条问题: " + problems);
        assertTrue(problems.get(0).contains("引用的符号无法解析"), problems.get(0));
        assertTrue(problems.get(0).contains("convertDependencySection"), problems.get(0));
    }

    /** 「已收到清单」不能是自证：声明为 true 就必须真的把清单列出来（CLS-011）。 */
    @Test
    void briefedInventoryClaimRequiresTheInventoryItself() throws IOException {
        JsonNode mutated = read("regeneration-0001.json");
        ((ObjectNode) mutated).putArray("passedInventory");
        assertEquals(true, mutated.get("newSubagent").get("briefedWithInventory").asBoolean(), "前置样本必须声明已收到清单");
        Path temporary = REPOSITORY_ROOT.resolve("build/tmp/empty-inventory-regeneration.json");
        Files.createDirectories(temporary.getParent());
        new ObjectMapper().writeValue(temporary.toFile(), mutated);

        List<String> problems = DecisionRecordValidator.validate(temporary).problems();

        List<String> inventoryProblems = problems.stream()
                .filter(problem -> problem.contains("briefedWithInventory"))
                .toList();
        assertEquals(1, inventoryProblems.size(), () -> "空清单必须且只能命中「自证」这一条检查: " + problems);
        assertTrue(inventoryProblems.get(0).contains("自证"), inventoryProblems.get(0));
    }

    @Test
    void directoryValidationIsDeterministic() throws IOException {
        List<DecisionRecordValidator.Result> first = DecisionRecordValidator.validateDirectory(INVALID_RECORDS);
        List<DecisionRecordValidator.Result> second = DecisionRecordValidator.validateDirectory(INVALID_RECORDS);
        assertEquals(first.size(), second.size());
        Map<String, List<String>> firstProblems = new LinkedHashMap<>();
        for (DecisionRecordValidator.Result result : first) {
            firstProblems.put(result.file().getFileName().toString(), result.problems());
        }
        List<String> order = new ArrayList<>(firstProblems.keySet());
        for (DecisionRecordValidator.Result result : second) {
            String fileName = result.file().getFileName().toString();
            assertEquals(
                    firstProblems.get(fileName),
                    result.problems(),
                    () -> "同一目录两次校验的问题列表必须逐项相同（含顺序）: " + fileName);
        }
        assertEquals(order, new ArrayList<>(firstProblems.keySet()), "记录处理顺序必须按文件名稳定");
    }
}
