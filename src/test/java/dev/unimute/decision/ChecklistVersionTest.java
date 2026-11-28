package dev.unimute.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 监测清单版本化的行为契约（v1 记录 / v2 记录交叉校验）。
 *
 * <p>裁决时确认过的三点：
 * <ol>
 *   <li>v1 记录在支持 v2 的校验器上行为不变——按记录自己声明的版本加载清单；</li>
 *   <li>v2 记录若谎报 v1，必须被拒（清单条目数对不上）；</li>
 *   <li>v2 的新增项 M5 是**强制**的，不是可选——少一项即拒绝。</li>
 * </ol>
 */
class ChecklistVersionTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path ROUND1 = REPOSITORY_ROOT.resolve("records/round1/monitoring-0001.json");
    private static final Path ROUND2 = REPOSITORY_ROOT.resolve("records/round2/monitoring-2001.json");

    @Test
    void v1RecordsKeepWorkingUnderTheV2CapableValidator() throws IOException {
        DecisionRecordValidator.Result result = DecisionRecordValidator.validate(ROUND1);
        assertTrue(result.isValid(), result::toString);

        Checklist v1 = Checklist.forVersion(REPOSITORY_ROOT, "v1");
        assertEquals(4, v1.items().size(), "v1 仍然是四项");
        assertEquals(List.of("M1", "M2", "M3", "M4"), v1.items().stream().map(Checklist.Item::id).toList());
    }

    @Test
    void v2ChecklistAddsExactlyOneMandatoryItem() throws IOException {
        Checklist v2 = Checklist.forVersion(REPOSITORY_ROOT, "v2");
        assertEquals(5, v2.items().size());
        assertEquals("M5", v2.items().get(4).id());
        assertTrue(v2.items().get(4).title().contains("契约测试"), "M5 监测的是契约文件是否被篡改");
    }

    @Test
    void v2RecordClaimingV1ChecklistIsRejected(@TempDir Path directory) throws IOException {
        Path record = mutated(directory, "claims-v1", node -> node.put("checklistVersion", "v1"));

        DecisionRecordValidator.Result result = DecisionRecordValidator.validate(record);

        assertFalse(result.isValid(), "v2 记录谎报 v1 必须被拒，否则 v2 的新增项可以被一句声明绕过");
        assertTrue(
                result.problems().stream().anyMatch(problem -> problem.contains("监测项未逐项覆盖")),
                result::toString);
    }

    @Test
    void v2RecordWithoutTheNewItemIsRejected(@TempDir Path directory) throws IOException {
        Path record = mutated(directory, "missing-m5", node -> {
            var items = node.withArray("items");
            items.remove(items.size() - 1);
        });

        DecisionRecordValidator.Result result = DecisionRecordValidator.validate(record);

        assertFalse(result.isValid(), "v2 的第五项是强制的，缺项必须拒绝");
        assertTrue(
                result.problems().stream().anyMatch(problem -> problem.contains("监测项未逐项覆盖")),
                result::toString);
    }

    @Test
    void unknownChecklistVersionFailsLoudly(@TempDir Path directory) throws IOException {
        Path record = mutated(directory, "unknown-version", node -> node.put("checklistVersion", "v99"));

        assertThrows(RuntimeException.class, () -> DecisionRecordValidator.validate(record));
    }

    /** 复制真实记录后做单点修改，避免手写样本与真实记录形态脱节。 */
    private static Path mutated(Path directory, String name, java.util.function.Consumer<ObjectNode> change)
            throws IOException {
        ObjectNode node = (ObjectNode) JsonSchemaLite.readJson(ROUND2);
        change.accept(node);
        Path target = directory.resolve(name + ".json");
        Files.createDirectories(target.getParent());
        new ObjectMapper().writeValue(target.toFile(), node);
        return target;
    }

    @Test
    void everyMonitoringRecordInRecordsDeclaresAKnownVersion() throws IOException {
        List<Path> files;
        try (Stream<Path> stream = Files.walk(REPOSITORY_ROOT.resolve("records"))) {
            files = stream.filter(path -> path.toString().endsWith(".json"))
                    .filter(path -> path.getFileName().toString().startsWith("monitoring"))
                    .sorted()
                    .toList();
        }
        assertFalse(files.isEmpty());
        for (Path file : files) {
            String version = JsonSchemaLite.readJson(file).path("checklistVersion").asText("");
            assertTrue(version.matches("v[0-9]+"), "监测记录必须声明清单版本: " + file);
            Checklist.forVersion(REPOSITORY_ROOT, version);
        }
    }
}
