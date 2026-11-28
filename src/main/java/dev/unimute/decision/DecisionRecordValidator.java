package dev.unimute.decision;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * 决策记录校验器：schema 负责结构，本类负责结构之外无法表达的语义约束
 * （条款是否存在、命令是否存在、跨记录引用是否成立、监测清单是否被逐项覆盖、结果是否自相矛盾）。
 *
 * <p>两级校验缺一不可：只有 schema 会漏掉“不明文写出的胡说”，只有语义校验会漏掉“字段缺失”。
 *
 * <p>语义层逐项核对的可核对事实：
 *
 * <ul>
 *   <li>拒绝记录：条款存在、命令存在、缺陷陈述有具体锚点，且每条修正指令的 {@code target} 也必须有具体锚点
 *       （失败码 / 文件:行 / 方法引用 / 文件名）——否则“修一下转换器”这类空泛指令会通过；
 *   <li>重生成记录：原拒绝记录可解析、{@code passedInventory[].evidenceRef} 可核对
 *       （类#方法 反射解析 / 仓库内路径真实存在）、{@code carryOver.files} 真实存在、
 *       {@code newSubagent.id} 在同一记录目录内唯一；
 *   <li>监测记录：清单逐项覆盖、结论与逐项结果一致，且违规引用的 {@code artifactRef} 必须出现在
 *       {@code artifactsReviewed} 中——不许引用没评审过的产出。
 * </ul>
 *
 * <p>问题列表按记录内的书写顺序与文件名顺序生成，同一目录的两次校验得到逐项相同的列表。
 */
public final class DecisionRecordValidator {

    private static final Map<String, String> SCHEMA_BY_TYPE = Map.of(
            "REJECTION", "schema/decision/rejection.schema.json",
            "REGENERATION", "schema/decision/regeneration.schema.json",
            "MONITORING", "schema/decision/monitoring.schema.json");

    /** 提示词明确点名的空泛理由；出现即判无效，不再谈判。 */
    /** 文件名后缀不是方法名：`DecisionRecordValidator.java` 里的 `java` 不能被当成方法引用。 */
    private static final Set<String> FILE_EXTENSIONS =
            Set.of("java", "json", "md", "toml", "txt", "gradle", "class", "jar", "schema");

    private static final Pattern HASH_SYMBOL =
            Pattern.compile("([A-Za-z_][A-Za-z0-9_.]*)#([A-Za-z_][A-Za-z0-9_]*)");
    private static final Pattern DOTTED_SYMBOL =
            Pattern.compile("\\b([A-Z][A-Za-z0-9_]*)\\.([a-z][A-Za-z0-9_]*)\\b");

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
        return validate(recordFile, indexOf(recordsBeside(recordFile)));
    }

    /**
     * 单文件校验也把同目录的其它记录纳入索引：跨记录引用（原拒绝记录、newSubagent.id 唯一性）
     * 只有在目录范围内才可核对。目录不可读时 IOException 直接抛出，不降级为“只看本文件”。
     */
    private static List<Path> recordsBeside(Path recordFile) throws IOException {
        Path absolute = recordFile.toAbsolutePath().normalize();
        Path directory = absolute.resolveSibling(".");
        List<Path> files = new ArrayList<>();
        try (Stream<Path> stream = Files.list(directory)) {
            for (Path path : stream.filter(candidate -> candidate.toString().endsWith(".json")).sorted().toList()) {
                files.add(path.toAbsolutePath().normalize());
            }
        }
        if (!files.contains(absolute)) {
            files.add(absolute);
        }
        return List.copyOf(files);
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
            case "REGENERATION" -> checkRegeneration(record, recordFile, repositoryRoot, index, problems);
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
            String target = correction.path("target").asText("");
            if (!hasConcreteAnchor(target)) {
                problems.add("修正指令的 target 缺少具体锚点（失败码 / 文件:行 / 方法引用 / 文件名），"
                        + "空泛指令无法执行: \"" + target + "\"");
            }
            problems.addAll(checkSymbolReferences(repositoryRoot, "修正指令的 target", target));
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
        problems.addAll(checkSymbolReferences(repositoryRoot, "defectSummary", summary));
    }

    /**
     * 符号解析：记录里写出的 {@code 类#方法} 与 {@code 类.方法} 必须真的存在。
     *
     * <p>只对「类在我们源码里」的引用做判定：类找不到就当作外部/JDK 引用跳过，避免误判；
     * 类存在但方法不存在即失败（这正是 "FabricConverter.convertDependencySection" 这类伪造锚点暴露的地方）。
     * 正则锚点只能证明"看起来像锚点"，这里证明"锚点指向的东西存在"。
     */
    private static List<String> checkSymbolReferences(Path repositoryRoot, String where, String text) {
        List<String> problems = new ArrayList<>();
        for (String reference : symbolReferences(text)) {
            RecordReferenceResolver.Resolution resolution =
                    RecordReferenceResolver.resolveSymbol(repositoryRoot, reference);
            if (!resolution.resolved() && !resolution.detail().startsWith(RecordReferenceResolver.UNKNOWN_CLASS_PREFIX)) {
                problems.add(where + " 引用的符号无法解析: \"" + reference + "\"，" + resolution.detail());
            }
        }
        return problems;
    }

    private static List<String> symbolReferences(String text) {
        List<String> references = new ArrayList<>();
        Matcher hashForm = HASH_SYMBOL.matcher(text);
        while (hashForm.find()) {
            references.add(hashForm.group(1) + "#" + hashForm.group(2));
        }
        Matcher dottedForm = DOTTED_SYMBOL.matcher(text);
        while (dottedForm.find()) {
            String owner = dottedForm.group(1);
            String method = dottedForm.group(2);
            if (FILE_EXTENSIONS.contains(method)) {
                continue;
            }
            if (!references.contains(owner + "#" + method)) {
                references.add(owner + "#" + method);
            }
        }
        return references;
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
            JsonNode record,
            Path recordFile,
            Path repositoryRoot,
            Map<String, RecordIndexEntry> index,
            List<String> problems) {
        String rejectionId = record.path("originalRejection").path("recordId").asText("");
        RecordIndexEntry rejection = index.get(rejectionId);
        if (rejection == null) {
            problems.add("originalRejection.recordId 在同批记录中不存在: " + rejectionId);
        } else {
            if (!"REJECTION".equals(rejection.recordType())) {
                problems.add(rejectionId + " 不是拒绝记录，而是 " + rejection.recordType());
            }
            if (!"REJECTED".equals(rejection.disposition())) {
                problems.add(rejectionId + " 的 disposition 不是 REJECTED，不能作为重生成依据");
            }
        }
        for (JsonNode file : record.path("carryOver").path("files")) {
            String reference = file.asText("");
            RecordReferenceResolver.Resolution resolution =
                    RecordReferenceResolver.resolveCarryOverFile(repositoryRoot, reference);
            if (!resolution.resolved()) {
                problems.add("carryOver.files 交接的文件在仓库中解析不到: \"" + reference + "\"，"
                        + resolution.detail() + "（交接不存在的文件等于让新子 AI 从零开始）");
            }
        }
        int decisionCount = record.path("carryOver").path("decisions").size();
        if (decisionCount == 0) {
            problems.add("carryOver.decisions 为空：重生成必须交接已作出的裁决与口径，否则等于让新子 AI 从零开始（CLS-011）");
        }
        boolean briefed = record.path("newSubagent").path("briefedWithInventory").asBoolean(false);
        if (briefed && record.path("passedInventory").isEmpty()) {
            problems.add("newSubagent.briefedWithInventory 声明为 true，但 passedInventory 为空："
                    + "「已收到清单」没有任何可核对的对象，属于自证（CLS-011）——清单必须以条目形式列出，"
                    + "每条带可解析的 evidenceRef");
        }
        int position = 0;
        for (JsonNode entry : record.path("passedInventory")) {
            position++;
            String evidenceRef = entry.path("evidenceRef").asText("");
            RecordReferenceResolver.Resolution resolution =
                    RecordReferenceResolver.resolveEvidence(repositoryRoot, evidenceRef);
            if (!resolution.resolved()) {
                problems.add("passedInventory 第 " + position + " 项的 evidenceRef 无法核对: \"" + evidenceRef
                        + "\"，" + resolution.detail());
            }
        }
        String newSubagentId = record.path("newSubagent").path("id").asText("");
        List<String> clashing = new ArrayList<>();
        if (!newSubagentId.isBlank()) {
            for (RecordIndexEntry entry : index.values()) {
                boolean otherRecord = !entry.file().equals(recordFile.toAbsolutePath().normalize());
                if (otherRecord && entry.newSubagentId().equals(newSubagentId)) {
                    clashing.add(entry.file().getFileName().toString());
                }
            }
        }
        if (!clashing.isEmpty()) {
            problems.add("newSubagent.id 在同一记录目录内重复: \"" + newSubagentId + "\" 已被 "
                    + clashing + " 使用（本记录 " + recordFile.getFileName() + "）");
        }
    }

    private static void checkMonitoring(JsonNode record, Path repositoryRoot, List<String> problems) {
        String declaredVersion = record.path("checklistVersion").asText("");
        Checklist checklist = Checklist.forVersion(repositoryRoot, declaredVersion);
        if (!checklist.version().equals(declaredVersion)) {
            problems.add("checklistVersion 必须为 " + checklist.version() + "，实际 " + declaredVersion);
        }
        ClauseRegistry clauses = ClauseRegistry.forRepository(repositoryRoot);
        Set<String> reviewed = new LinkedHashSet<>();
        for (JsonNode artifact : record.path("artifactsReviewed")) {
            reviewed.add(artifact.asText(""));
        }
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
                    String artifactRef = violation.path("artifactRef").asText("");
                    if (!reviewed.contains(artifactRef)) {
                        problems.add("监测项 " + id + " 的违规记录引用了未评审的产出: \"" + artifactRef
                                + "\"（artifactsReviewed 中不存在，已评审: " + reviewed + "）");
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
                            file.toAbsolutePath().normalize(),
                            record.path("recordType").asText(""),
                            record.path("disposition").asText(""),
                            record.path("newSubagent").path("id").asText("")));
        }
        return new LinkedHashMap<>(index);
    }

    private record RecordIndexEntry(Path file, String recordType, String disposition, String newSubagentId) {}
}
