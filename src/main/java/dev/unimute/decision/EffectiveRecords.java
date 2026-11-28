package dev.unimute.decision;

import com.fasterxml.jackson.databind.JsonNode;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 记录的有效视图：所有要「出结论」的消费方（校验器、监测汇总、以后给人看的报告）都从这里取值。
 *
 * <p>规则（CLS-023）：原记录是唯一的判定来源，勘误（{@code AMENDMENT}）只叠加说明。
 * <ul>
 *   <li>判定字段（outcome、items[].verdict、violations）永远返回原文的值，勘误碰不到它们；</li>
 *   <li>非判定字段返回「原文 + 该字段上的勘误陈述」，便于人和程序看到更正而不丢原文；</li>
 *   <li>指向判定字段的勘误在读取侧同样被拒绝，而不是被静默忽略。</li>
 * </ul>
 */
public final class EffectiveRecords {

    /** 一条记录 + 叠加在它上面的勘误（按 recordId 关联）。 */
    public record Entry(Path file, String recordId, JsonNode original, List<JsonNode> amendments) {

        /** 有效值：判定字段取原文，其余字段附勘误陈述。 */
        public String effectiveField(String pointer) {
            Optional<JsonNode> value = AmendmentChecks.resolve(original, pointer);
            if (value.isEmpty()) {
                throw new IllegalArgumentException("字段不存在: " + pointer + "（" + file.getFileName() + "）");
            }
            if (AmendmentChecks.isDecisionPath(pointer)) {
                return value.get().toString();
            }
            String statement = statementsFor(pointer);
            return statement.isEmpty() ? value.get().toString() : value.get().toString() + "  ← 勘误：" + statement;
        }

        /** 某字段上的勘误陈述；没有则返回空串。 */
        public String statementsFor(String pointer) {
            List<String> statements = new ArrayList<>();
            for (JsonNode amendment : amendments) {
                if (pointer.equals(amendment.path("targetPath").asText())) {
                    statements.add(amendment.path("statement").asText(""));
                }
            }
            return String.join("；", statements);
        }
    }

    private final Map<String, Entry> byRecordId;

    private EffectiveRecords(Map<String, Entry> byRecordId) {
        this.byRecordId = Map.copyOf(byRecordId);
    }

    /** 读整个仓库的 records/：每条记录与指向它的勘误配对。 */
    public static EffectiveRecords of(Path repositoryRoot) throws IOException {
        Path records = repositoryRoot.resolve("records");
        if (!Files.isDirectory(records)) {
            throw new IllegalArgumentException("仓库没有 records/ 目录，拒绝在空集合上给出结论: " + records);
        }
        List<Path> files = new ArrayList<>();
        try (var walk = Files.walk(records)) {
            walk.filter(path -> path.toString().endsWith(".json")).sorted().forEach(files::add);
        }

        Map<String, JsonNode> originals = new LinkedHashMap<>();
        List<JsonNode> amendments = new ArrayList<>();
        for (Path file : files) {
            JsonNode record = JsonSchemaLite.readJson(file);
            if ("AMENDMENT".equals(record.path("recordType").asText())) {
                amendments.add(record);
                continue;
            }
            originals.put(record.path("recordId").asText(""), record);
        }

        Map<String, Entry> entries = new LinkedHashMap<>();
        for (Path file : files) {
            JsonNode record = JsonSchemaLite.readJson(file);
            if ("AMENDMENT".equals(record.path("recordType").asText())) {
                continue;
            }
            String recordId = record.path("recordId").asText("");
            List<JsonNode> applied = amendments.stream()
                    .filter(amendment -> recordId.equals(amendment.path("targetRecord").asText("")))
                    .toList();
            entries.put(recordId, new Entry(file, recordId, record, applied));
        }
        return new EffectiveRecords(entries);
    }

    /** 全部记录的有效视图，按 recordId 排序。 */
    public List<Entry> entries() {
        return byRecordId.values().stream()
                .sorted((left, right) -> left.recordId().compareTo(right.recordId()))
                .toList();
    }

    public Optional<Entry> find(String recordId) {
        return Optional.ofNullable(byRecordId.get(recordId));
    }

    /** 记录里所有单调定位过的勘误目标，供汇总检查「每条勘误都落在了已冻结记录上」。 */
    public List<String> amendmentTargets() {
        List<String> targets = new ArrayList<>();
        for (Entry entry : entries()) {
            entry.amendments().forEach(amendment -> targets.add(
                    entry.recordId() + " " + amendment.path("targetPath").asText("")));
        }
        return List.copyOf(targets);
    }
}
