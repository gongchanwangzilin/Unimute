package dev.unimute.decision;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.contract.ClauseRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 门禁：records/ 下的**真实**决策记录（不是测试样本）必须全部通过校验器。
 * 每轮新增记录都会被自动纳入，不需要改这个测试。
 */
class RealRecordsTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();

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
        assertTrue(problems.isEmpty(), () -> "真实决策记录未通过校验: " + problems);
    }

    @Test
    void round2HasAtLeastOneRejectionAndOneRegeneration() throws IOException {
        List<String> types = new ArrayList<>();
        try (Stream<Path> files = Files.list(REPOSITORY_ROOT.resolve("records/round2"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).toList()) {
                types.add(dev.unimute.schema.JsonSchemaLite.readJson(file).path("recordType").asText(""));
            }
        }
        assertTrue(types.contains("REJECTION"), "第二轮必须留下真实拒绝记录，实际: " + types);
        assertTrue(types.contains("REGENERATION"), "第二轮必须留下真实重生成记录，实际: " + types);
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
}
