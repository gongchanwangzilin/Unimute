package dev.unimute.decision;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * 决策记录校验器：schema 负责结构，本类负责结构之外无法表达的语义约束
 * （条款是否存在、命令是否存在、跨记录引用是否成立、监测清单是否被逐项覆盖、结果是否自相矛盾）。
 *
 * <p>两级校验缺一不可：只有 schema 会漏掉“不明文写出的胡说”，只有语义校验会漏掉“字段缺失”。
 */
public final class DecisionRecordValidator {

    private static final Map<String, String> SCHEMA_BY_TYPE = Map.of(
            "REJECTION", "schema/decision/rejection.schema.json",
            "REGENERATION", "schema/decision/regeneration.schema.json",
            "MONITORING", "schema/decision/monitoring.schema.json");

    /** 提示词明确点名的空泛理由；出现即判无效，不再谈判。 */
    private static final List<String> BANNED_PHRASES = List.of("不符合契约", "不满足规范", "未通过检查", "不合格");

    private DecisionRecordValidator() {}

    public record Result(Path file, List<String> problems) {
        public boolean isValid() {
            return problems.isEmpty();
        }

        @Override
        public String toString() {
            return isValid() ? file + ": OK" : file + ": " + problems.size() + " 个问题 " + problems;
        }
    }

    public static Result validate(Path recordFile) throws IOException {
        return validate(recordFile, indexOf(List.of(recordFile)));
    }

    public static List<Result> validateDirectory(Path recordsDirectory) throws IOException {
        List<Path> files;
        try (Stream<Path> stream = Files.list(recordsDirectory)) {
            files = stream.filter(path -> path.toString().endsWith(".json")).sorted().toList();
        }
        if (files.isEmpty()) {
            throw new IllegalArgumentException("记录目录中没有 .json 记录，拒绝在空目录上给出结论: " + recordsDirectory);
        }
        Map<String, RecordIndexEntry> index = indexOf(files);
        List<Result> results = new ArrayList<>();
        for (Path file : files) {
            results.add(validate(file, index));
        }
        return List.copyOf(results);
    }

    private static Result validate(Path recordFile, Map<String, RecordIndexEntry> index) throws IOException {
        JsonNode record = JsonSchemaLite.readJson(recordFile);
        List<String> problems = new ArrayList<>();
        String recordType = record.path("recordType").asText("");
        String schemaPath = SCHEMA_BY_TYPE.get(recordType);
        if (schemaPath == null) {
            problems.add("recordType 必须是 " + SCHEMA_BY_TYPE.keySet() + " 之一，实际 \"" + recordType + "\"");
            return new Result(recordFile, List.copyOf(problems));
        }
        Path repositoryRoot = ClauseRegistry.resolveRepositoryRoot();
        problems.addAll(JsonSchemaLite.validate(repositoryRoot.resolve(schemaPath), record));
        switch (recordType) {
            case "REJECTION" -> checkRejection(record, repositoryRoot, problems);
            case "REGENERATION" -> checkRegeneration(record, index, problems);
            case "MONITORING" -> checkMonitoring(record, repositoryRoot, problems);
            default -> problems.add("未覆盖的记录类型: " + recordType);
        }
        return new Result(recordFile, List.copyOf(problems));
    }

    private static void checkRejection(JsonNode record, Path repositoryRoot, List<String> problems) {
        ClauseRegistry clauses = ClauseRegistry.forRepository(repositoryRoot);
        for (JsonNode clause : record.path("clauses")) {
            if (clauses.find(clause.asText()).isEmpty()) {
                problems.add("引用了不存在的契约条款: " + clause.asText());
            }
        }
        CommandCatalog commands = CommandCatalog.forRepository(repositoryRoot);
        for (JsonNode correction : record.path("corrections")) {
            String commandId = correction.path("commandId").asText("");
            if (!commands.contains(commandId)) {
                problems.add("修正指令引用了不存在的验证命令 id: \"" + commandId + "\"（可用: " + commands.commands().stream()
                        .map(CommandCatalog.Command::id).toList() + "）");
            }
        }
        String summary = record.path("defectSummary").asText("");
        for (String banned : BANNED_PHRASES) {
            if (summary.contains(banned)) {
                problems.add("defectSummary 含有被禁止的空泛理由措辞: \"" + banned + "\"");
            }
        }
        if (!hasConcreteAnchor(summary)) {
            problems.add("defectSummary 缺少具体锚点（失败码 / 文件:行 / 测试方法引用），属于空泛理由: \"" + summary + "\"");
        }
    }

    /**
     * 具体性判定：必须能指向代码或位置。这是可判定的——有锚点即具体，没有就不是。
     */
    static boolean hasConcreteAnchor(String summary) {
        String normalized = summary.toUpperCase(Locale.ROOT);
        boolean hasCode = summary.matches(".*[A-Z][A-Z0-9_]{3,}.*");
        boolean hasFileRef = summary.matches(".*[\\w./-]+\\.(java|json|md|gradle).*");
        boolean hasLineRef = summary.matches(".*:\\d+.*");
        boolean hasMethodRef = summary.contains("#");
        return hasCode || hasFileRef || hasLineRef || hasMethodRef || normalized.contains("CLS-");
    }

    private static void checkRegeneration(
            JsonNode record, Map<String, RecordIndexEntry> index, List<String> problems) {
        String rejectionId = record.path("originalRejection").path("recordId").asText("");
        RecordIndexEntry rejection = index.get(rejectionId);
        if (rejection == null) {
            problems.add("originalRejection.recordId 在同批记录中不存在: " + rejectionId);
            return;
        }
        if (!"REJECTION".equals(rejection.recordType())) {
            problems.add(rejectionId + " 不是拒绝记录，而是 " + rejection.recordType());
        }
        if (!"REJECTED".equals(rejection.disposition())) {
            problems.add(rejectionId + " 的 disposition 不是 REJECTED，不能作为重生成依据");
        }
    }

    private static void checkMonitoring(JsonNode record, Path repositoryRoot, List<String> problems) {
        String declaredVersion = record.path("checklistVersion").asText("");
        Checklist checklist = Checklist.forVersion(repositoryRoot, declaredVersion);
        if (!checklist.version().equals(declaredVersion)) {
            problems.add("checklistVersion 必须为 " + checklist.version() + "，实际 " + declaredVersion);
        }
        ClauseRegistry clauses = ClauseRegistry.forRepository(repositoryRoot);
        JsonNode items = record.path("items");
        List<Checklist.Item> expected = checklist.items();
        List<String> seen = new ArrayList<>();
        boolean anyViolation = false;
        for (int position = 0; position < items.size(); position++) {
            JsonNode item = items.get(position);
            String id = item.path("id").asText("");
            seen.add(id);
            if (position < expected.size()) {
                Checklist.Item expectedItem = expected.get(position);
                if (!expectedItem.id().equals(id)) {
                    problems.add("监测项顺序与固定清单不一致：第 " + (position + 1) + " 项应为 "
                            + expectedItem.id() + "，实际 " + id);
                } else if (!expectedItem.title().equals(item.path("title").asText(""))) {
                    problems.add("监测项 " + id + " 的标题被改写，固定清单为：\"" + expectedItem.title() + "\"");
                }
            }
            String result = item.path("result").asText("");
            if ("VIOLATION".equals(result)) {
                anyViolation = true;
                for (JsonNode violation : item.path("violations")) {
                    String clause = violation.path("clause").asText("");
                    if (clauses.find(clause).isEmpty()) {
                        problems.add("监测项 " + id + " 的违规记录引用了不存在的条款: " + clause);
                    }
                }
            }
        }
        List<String> expectedIds = expected.stream().map(Checklist.Item::id).toList();
        if (!seen.equals(expectedIds)) {
            problems.add("监测项未逐项覆盖固定清单：需要 " + expectedIds + "，实际 " + seen);
        }
        String outcome = record.path("outcome").asText("");
        String required = anyViolation ? "FAIL" : "PASS";
        if (!required.equals(outcome)) {
            problems.add("outcome 与逐项结果矛盾：存在 VIOLATION 时必须为 FAIL，否则必须为 PASS，实际 " + outcome);
        }
    }

    private static Map<String, RecordIndexEntry> indexOf(List<Path> files) throws IOException {
        Map<String, RecordIndexEntry> index = new TreeMap<>();
        for (Path file : files) {
            JsonNode record = JsonSchemaLite.readJson(file);
            String id = record.path("recordId").asText("");
            if (id.isBlank()) {
                continue;
            }
            index.put(
                    id,
                    new RecordIndexEntry(
                            file, record.path("recordType").asText(""), record.path("disposition").asText("")));
        }
        return new LinkedHashMap<>(index);
    }

    private record RecordIndexEntry(Path file, String recordType, String disposition) {}
}
