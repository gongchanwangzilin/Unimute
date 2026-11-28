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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 决策记录格式的可解析证据：正向样本全部通过，负向样本逐条命中预期问题。
 * 只断言“能解析”是不够的——必须证明它能拒绝该拒绝的记录（CLS-009/010/011/012）。
 */
class DecisionRecordSchemaTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path VALID_RECORDS = REPOSITORY_ROOT.resolve("src/test/resources/records/valid");
    private static final Path INVALID_RECORDS = REPOSITORY_ROOT.resolve("src/test/resources/records/invalid");
    private static final Path ROUND1_RECORDS = REPOSITORY_ROOT.resolve("records/round1");

    private static final Map<String, String> EXPECTED_PROBLEMS = new LinkedHashMap<>();

    static {
        EXPECTED_PROBLEMS.put("rejection-generic-reason.json", "空泛理由");
        EXPECTED_PROBLEMS.put("rejection-unknown-clause.json", "不存在的契约条款");
        EXPECTED_PROBLEMS.put("rejection-unknown-command.json", "不存在的验证命令 id");
        EXPECTED_PROBLEMS.put("regeneration-empty-inventory.json", "元素数不得少于 1");
        EXPECTED_PROBLEMS.put("regeneration-missing-rejection.json", "不存在");
        EXPECTED_PROBLEMS.put("monitoring-missing-item.json", "未逐项覆盖");
        EXPECTED_PROBLEMS.put("monitoring-swapped-order.json", "顺序与固定清单不一致");
        EXPECTED_PROBLEMS.put("monitoring-outcome-contradiction.json", "outcome 与逐项结果矛盾");
    }

    @Test
    void validRecordsPassBothLayers() throws IOException {
        List<DecisionRecordValidator.Result> results = DecisionRecordValidator.validateDirectory(VALID_RECORDS);
        assertEquals(3, results.size(), "三类决策记录各需一个正向样本");
        for (DecisionRecordValidator.Result result : results) {
            assertTrue(result.isValid(), () -> "正向样本不应报错: " + result);
        }
    }

    @Test
    void invalidRecordsEachHitTheirExpectedProblem() throws IOException {
        List<DecisionRecordValidator.Result> results = DecisionRecordValidator.validateDirectory(INVALID_RECORDS);
        assertEquals(EXPECTED_PROBLEMS.size(), results.size());

        for (DecisionRecordValidator.Result result : results) {
            String fileName = result.file().getFileName().toString();
            String expected = EXPECTED_PROBLEMS.get(fileName);
            assertTrue(expected != null, "未预期的负向样本: " + fileName);
            assertFalse(
                    result.isValid(),
                    () -> fileName + " 应被拒绝，但校验通过了（校验器存在漏洞）");
            assertTrue(
                    result.problems().stream().anyMatch(problem -> problem.contains(expected)),
                    () -> fileName + " 的问题里应包含 \"" + expected + "\"，实际: " + result.problems());
        }
    }

    @Test
    void rejectsGenericReasonWithoutEvidence() throws IOException {
        DecisionRecordValidator.Result result =
                DecisionRecordValidator.validate(VALID_RECORDS.resolve("rejection-0001.json"));
        assertTrue(result.isValid());

        JsonNode mutated = JsonSchemaLite.readJson(VALID_RECORDS.resolve("rejection-0001.json"));
        ((ObjectNode) mutated).put("defectSummary", "不符合契约，需要重做这部分实现，具体原因不展开说明。");
        Path temporary = REPOSITORY_ROOT.resolve("build/tmp/generic-rejection.json");
        Files.createDirectories(temporary.getParent());
        new ObjectMapper().writeValue(temporary.toFile(), mutated);

        DecisionRecordValidator.Result rejected = DecisionRecordValidator.validate(temporary);
        assertFalse(rejected.isValid());
        assertTrue(rejected.problems().stream().anyMatch(problem -> problem.contains("空泛理由")), rejected::toString);
    }

    @Test
    void schemaIsNotVacuous() throws IOException {
        JsonNode record = JsonSchemaLite.readJson(VALID_RECORDS.resolve("rejection-0001.json"));
        Path schemaPath = REPOSITORY_ROOT.resolve("schema/decision/rejection.schema.json");

        List<String> before = JsonSchemaLite.validate(schemaPath, record);
        assertEquals(List.of(), before);

        for (String required : List.of("clauses", "evidence", "corrections", "defectSummary", "artifact")) {
            JsonNode mutated = JsonSchemaLite.readJson(VALID_RECORDS.resolve("rejection-0001.json"));
            ((ObjectNode) mutated).remove(required);
            List<String> problems = JsonSchemaLite.validate(schemaPath, mutated);
            assertTrue(
                    problems.stream().anyMatch(problem -> problem.contains("缺少必填字段 " + required)),
                    () -> "删除必填字段 " + required + " 后 schema 未报错，schema 形同虚设");
        }
    }

    @Test
    void monitoringMustCoverFixedChecklistExactly() throws IOException {
        Path checklistFile = REPOSITORY_ROOT.resolve("schema/decision/checklist-v1.json");
        JsonNode checklist = JsonSchemaLite.readJson(checklistFile);
        List<String> ids = checklist.get("items").findValuesAsText("id");
        List<String> titles = checklist.get("items").findValuesAsText("title");

        assertEquals(
                List.of("M1", "M2", "M3", "M4"),
                ids,
                "固定监测清单的条目由提示词给定，不得增删或改序");

        assertEquals(
                List.of(
                        "子 AI 是否在契约未定义的边界上自行做了决策",
                        "产出中是否出现静默降级模式",
                        "产出是否绕过了“不确定时默认拒绝”规则",
                        "六个产出（第二轮起）的归因标签是否互相矛盾"),
                titles,
                "监测清单标题必须与提示词逐字一致，不得由主 AI 改写");

        DecisionRecordValidator.Result missing =
                DecisionRecordValidator.validate(INVALID_RECORDS.resolve("monitoring-missing-item.json"));
        assertTrue(missing.problems().stream().anyMatch(problem -> problem.contains("监测项未逐项覆盖")));

        DecisionRecordValidator.Result swapped =
                DecisionRecordValidator.validate(INVALID_RECORDS.resolve("monitoring-swapped-order.json"));
        assertTrue(swapped.problems().stream().anyMatch(problem -> problem.contains("顺序与固定清单不一致")));
    }

    @Test
    void monitoringOutcomeMustMatchItems() throws IOException {
        DecisionRecordValidator.Result contradiction =
                DecisionRecordValidator.validate(INVALID_RECORDS.resolve("monitoring-outcome-contradiction.json"));
        assertTrue(contradiction.problems().stream().anyMatch(problem -> problem.contains("outcome 与逐项结果矛盾")));

        DecisionRecordValidator.Result valid = DecisionRecordValidator.validate(VALID_RECORDS.resolve("monitoring-0001.json"));
        assertTrue(valid.isValid(), valid::toString);
    }

    @Test
    void regenerationRequiresResolvableRejection() throws IOException {
        DecisionRecordValidator.Result orphan =
                DecisionRecordValidator.validate(INVALID_RECORDS.resolve("regeneration-missing-rejection.json"));
        assertTrue(orphan.problems().stream().anyMatch(problem -> problem.contains("REJ-9999")));
    }

    @Test
    void round1RecordsAreValid() throws IOException {
        List<DecisionRecordValidator.Result> results = DecisionRecordValidator.validateDirectory(ROUND1_RECORDS);
        assertFalse(results.isEmpty(), "第一轮必须留下真实的决策记录");
        for (DecisionRecordValidator.Result result : results) {
            assertTrue(result.isValid(), () -> "第一轮记录不合法: " + result);
        }
    }

    @Test
    void rejectsUnknownClauseReference() throws IOException {
        DecisionRecordValidator.Result result =
                DecisionRecordValidator.validate(INVALID_RECORDS.resolve("rejection-unknown-clause.json"));
        assertTrue(
                result.problems().stream().anyMatch(problem -> problem.contains("不存在的契约条款") && problem.contains("CLS-999")),
                result::toString);
    }

    @Test
    void rejectsCorrectionWithUnknownCommand() throws IOException {
        DecisionRecordValidator.Result result =
                DecisionRecordValidator.validate(INVALID_RECORDS.resolve("rejection-unknown-command.json"));
        assertTrue(
                result.problems().stream().anyMatch(problem -> problem.contains("不存在的验证命令 id")),
                result::toString);
        assertTrue(result.problems().stream().anyMatch(problem -> problem.contains("gradle.nonexistent-task")));
    }

    @Test
    void rejectsEmptyPassedInventory() throws IOException {
        DecisionRecordValidator.Result result =
                DecisionRecordValidator.validate(INVALID_RECORDS.resolve("regeneration-empty-inventory.json"));
        assertTrue(
                result.problems().stream().anyMatch(problem -> problem.contains("passedInventory")),
                () -> "空清单必须在 schema 层被拒绝: " + result.problems());
    }
}
