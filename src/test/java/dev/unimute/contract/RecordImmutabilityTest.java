package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 第六轮致命项（人工复核在 61567b9 上复现）的端到端回归：
 * 「改历史记录的判定字段 + 追加一条带 AMEND_RECORD 的拒绝记录 → freezeContract 照样放行」。
 *
 * <p>这里在临时仓库里跑真实的 {@link ContractFreezer#freeze}，不经过任何测试替身：
 * 攻击要能在门禁上被拒，断言的是 freezer 本身的行为与「拒绝时清单一个字节都没动」。
 */
class RecordImmutabilityTest {

    private static final String REASON =
            "CLS-012 归档：新增 %d 项、变更 %d 项、移除 %d 项——记录只增不改的回归样本，path records/round2/monitoring-2001.json";

    @Test
    void rewritingAHistoryRecordAndAppendingAnAmendmentInstructionIsRejected(@TempDir Path repository) throws Exception {
        buildRepository(repository);
        ContractFreezer.freeze(repository, reason(4, 0, 0));
        byte[] manifestBefore = Files.readAllBytes(repository.resolve(ContractFreezer.MANIFEST_PATH));

        Path monitoring = repository.resolve("records/round2/monitoring-2001.json");
        Files.writeString(monitoring, """
                {
                  "recordType": "MONITORING",
                  "recordId": "MON-2001",
                  "round": 2,
                  "outcome": "PASS",
                  "violations": []
                }
                """);
        Files.writeString(repository.resolve("records/round6/rejection-6002.json"), """
                {
                  "recordType": "REJECTION",
                  "recordId": "REJ-6002",
                  "corrections": [
                    {"action": "AMEND_RECORD", "target": "records/round2/monitoring-2001.json 表述统一"}
                  ]
                }
                """);

        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class, () -> ContractFreezer.freeze(repository, reason(1, 1, 0)));
        assertTrue(refused.getMessage().contains("只增不改"), refused.getMessage());
        assertTrue(refused.getMessage().contains("records/round2/monitoring-2001.json"), refused.getMessage());
        assertTrue(refused.getMessage().contains("AMENDMENT"), "拒绝信息必须指向合法通路: " + refused.getMessage());

        assertArrayEqualsBytes(manifestBefore, Files.readAllBytes(repository.resolve(ContractFreezer.MANIFEST_PATH)));
    }

    @Test
    void rewritingWithoutAnyInstructionIsRejectedToo(@TempDir Path repository) throws Exception {
        buildRepository(repository);
        ContractFreezer.freeze(repository, reason(4, 0, 0));
        byte[] manifestBefore = Files.readAllBytes(repository.resolve(ContractFreezer.MANIFEST_PATH));

        Path monitoring = repository.resolve("records/round2/monitoring-2001.json");
        Files.writeString(monitoring, Files.readString(monitoring).replace("\"FAIL\"", "\"PASS\""));

        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class, () -> ContractFreezer.freeze(repository, reason(0, 1, 0)));
        assertTrue(refused.getMessage().contains("只增不改"), refused.getMessage());
        assertArrayEqualsBytes(manifestBefore, Files.readAllBytes(repository.resolve(ContractFreezer.MANIFEST_PATH)));
    }

    @Test
    void appendingANewRecordIsStillAllowed(@TempDir Path repository) throws Exception {
        buildRepository(repository);
        ContractFreezer.freeze(repository, reason(4, 0, 0));

        Files.writeString(repository.resolve("records/round6/amendment-6001.json"), """
                {"recordType": "AMENDMENT", "recordId": "AMD-6001"}
                """);

        ContractFreezer.Outcome outcome = ContractFreezer.freeze(
                repository,
                "CLS-012 归档：新增 1 项、变更 0 项、移除 0 项——记录只增不改：新增 records/round6/amendment-6001.json");
        assertEquals(List.of("records/round6/amendment-6001.json"), outcome.added());
        assertNotEquals(0, outcome.changed().size() + outcome.added().size());
    }

    private static String reason(int added, int changed, int removed) {
        return String.format(REASON, added, changed, removed);
    }

    private static void assertArrayEqualsBytes(byte[] expected, byte[] actual) {
        assertEquals(java.util.HexFormat.of().formatHex(expected), java.util.HexFormat.of().formatHex(actual),
                "拒绝重算时清单必须一个字节都不动");
    }

    /** 最小但真实的仓库骨架：契约条款、记录目录、测试目录；freeze 只看这些根。 */
    private static void buildRepository(Path repository) throws IOException {
        Files.createDirectories(repository.resolve("contracts"));
        git(repository, "init", "-q");
        Files.createDirectories(repository.resolve("schema"));
        Files.createDirectories(repository.resolve("src/test/java/dev/unimute"));
        Files.createDirectories(repository.resolve("records/round2"));
        Files.createDirectories(repository.resolve("records/round6"));

        Files.writeString(repository.resolve("contracts/clauses.json"), """
                {
                  "registryVersion": "1",
                  "clauses": [
                    {
                      "id": "CLS-012",
                      "title": "记录必须可追溯",
                      "statement": "记录里的每个结论都要能被复核，改写历史即失去可追溯性。",
                      "enforcedBy": [{"kind": "TEST", "ref": "dev.unimute.contract.RecordImmutabilityTest#rewritingWithoutAnyInstructionIsRejectedToo"}]
                    }
                  ]
                }
                """);
        Files.writeString(repository.resolve("contracts/verification-commands.json"), """
                {"commands": []}
                """);
        Files.writeString(repository.resolve("src/test/java/dev/unimute/SampleTest.java"), """
                package dev.unimute;

                class SampleTest {
                    void sampleCase() {}
                }
                """);
        Files.writeString(repository.resolve("records/round2/monitoring-2001.json"), """
                {
                  "recordType": "MONITORING",
                  "recordId": "MON-2001",
                  "round": 2,
                  "outcome": "FAIL",
                  "violations": [{"artifactRef": "src/x.java", "clause": "CLS-012", "detail": "样本"}]
                }
                """);
        git(repository, "add", "-A");
        git(repository, "commit", "-m", "baseline");
    }

    /**
     * 夹具里的 git 调用。失败必须说明是哪条命令、在哪个临时仓库里失败——
     * 一个没有上下文的 IllegalStateException 只会让人去猜「是不是 gradle 环境坏了」。
     */
    private static void git(Path repository, String... arguments) {
        try {
            ContractFreezer.gitOutput(repository, arguments);
        } catch (IllegalStateException failed) {
            throw new IllegalStateException("临时仓库夹具的 git 命令失败：git "
                    + String.join(" ", arguments) + "（" + repository + "）", failed);
        }
    }
}
