package dev.unimute.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.contract.ClauseRegistry;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 门禁：records/ 下的**真实**决策记录（不是测试样本）必须全部通过校验器。
 *
 * <p>校验走的是同一个入口 {@link DecisionRecordValidator#validateDirectory(Path)}，
 * 因此格式（schema）与语义（条款/命令/证据/交接）两层同时生效——下面的变异用例证明这一点。
 */
class RealRecordsTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final Path ROUND2 = REPOSITORY_ROOT.resolve("records/round2");

    @Test
    void everyRealDecisionRecordValidates() throws IOException {
        List<Path> directories = roundDirectories();
        assertFalse(directories.isEmpty(), "records/ 下必须至少有一轮真实记录，否则该门禁形同虚设");

        List<String> problems = new ArrayList<>();
        for (Path directory : directories) {
            for (DecisionRecordValidator.Result result : DecisionRecordValidator.validateDirectory(directory)) {
                if (!result.isValid()) {
                    problems.add(result.toString());
                }
            }
        }
        for (Path file : rootRecords()) {
            DecisionRecordValidator.Result result = DecisionRecordValidator.validate(file);
            if (!result.isValid()) {
                problems.add(result.toString());
            }
        }
        assertTrue(problems.isEmpty(), () -> "真实决策记录未通过校验: " + problems);
    }

    @Test
    void round2HasAtLeastOneRejectionAndOneRegeneration() throws IOException {
        List<String> types = new ArrayList<>();
        try (Stream<Path> files = Files.list(ROUND2)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).toList()) {
                types.add(JsonSchemaLite.readJson(file).path("recordType").asText(""));
            }
        }
        assertTrue(types.contains("REJECTION"), "第二轮必须留下真实拒绝记录，实际: " + types);
        assertTrue(types.contains("REGENERATION"), "第二轮必须留下真实重生成记录，实际: " + types);
    }

    @Test
    void realRecordWithEmptyCorrectionsIsRejected(@TempDir Path directory) throws IOException {
        Path record = mutated(directory, "rejection-2001.json", "rejection-without-corrections", node -> {
            node.putArray("corrections");
        });

        DecisionRecordValidator.Result result = DecisionRecordValidator.validate(record);

        assertFalse(result.isValid(), "格式合法但修正指令为空的记录必须被拒绝");
        assertTrue(result.problems().stream().anyMatch(problem -> problem.contains("元素数不得少于 1")), result::toString);
    }

    @Test
    void realRecordWithEmptyInheritanceContextIsRejected(@TempDir Path directory) throws IOException {
        Path record = mutated(directory, "regeneration-2001.json", "regeneration-without-decisions", node -> {
            ((ObjectNode) node.get("carryOver")).putArray("decisions");
        });

        DecisionRecordValidator.Result result = DecisionRecordValidator.validate(record);

        assertFalse(result.isValid(), "格式合法但继承上下文为空的记录必须被拒绝（CLS-011）");
        assertTrue(result.problems().stream().anyMatch(problem -> problem.contains("carryOver.decisions 为空")), result::toString);
    }

    @Test
    void realRecordWithVagueCorrectionTargetIsRejected(@TempDir Path directory) throws IOException {
        Path record = mutated(directory, "rejection-2001.json", "rejection-vague-target", node -> {
            ((ObjectNode) node.get("corrections").get(0)).put("target", "修一下那个地方");
        });

        DecisionRecordValidator.Result result = DecisionRecordValidator.validate(record);

        assertFalse(result.isValid());
        assertTrue(
                result.problems().stream().anyMatch(problem -> problem.contains("修正指令的 target 缺少具体锚点")),
                result::toString);
    }

    /** records/ 根下的散装记录：它们同样会被读取侧（EffectiveRecords / amendmentsFor）读到，因此必须一并校验。 */
    private static List<Path> rootRecords() throws IOException {
        Path recordsRoot = REPOSITORY_ROOT.resolve("records");
        if (!Files.isDirectory(recordsRoot)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(recordsRoot)) {
            return stream.filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".json"))
                    .sorted()
                    .toList();
        }
    }

    private static List<Path> roundDirectories() throws IOException {
        Path recordsRoot = REPOSITORY_ROOT.resolve("records");
        if (!Files.isDirectory(recordsRoot)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(recordsRoot)) {
            return stream.filter(Files::isDirectory).sorted().toList();
        }
    }

    private static Path mutated(
            Path directory, String source, String targetName, java.util.function.Consumer<ObjectNode> change)
            throws IOException {
        ObjectNode node = (ObjectNode) JsonSchemaLite.readJson(ROUND2.resolve(source));
        change.accept(node);
        Path target = directory.resolve(targetName + ".json");
        Files.createDirectories(target.getParent());
        new ObjectMapper().writeValue(target.toFile(), node);
        return target;
    }
}
