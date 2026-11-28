package dev.unimute.decision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.contract.ClauseRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 勘误记录（AMENDMENT）的四条契约：合法形状能通过；哈希不符、指向判定字段、试图把 FAIL 改成通过都拒绝；
 * 读取侧「原文 + 勘误说明」可拼出，而判定字段永远取原文。
 */
class AmendmentRecordTest {

    private static final Path REPOSITORY = ClauseRegistry.resolveRepositoryRoot();

    @Test
    void realAmendmentsValidate() throws IOException {
        assertEquals(List.of(), AmendmentChecks.check(REPOSITORY.resolve("records/round6/amendment-6001.json"), REPOSITORY));
        assertEquals(List.of(), AmendmentChecks.check(REPOSITORY.resolve("records/round6/amendment-6002.json"), REPOSITORY));
    }

    @Test
    void amendmentWhoseTargetHashIsNotTheFrozenOneIsRefused(@TempDir Path repository) throws Exception {
        Path monitoring = seedMonitoring(repository);
        Path amendment = writeAmendment(
                repository, "/notes", "0".repeat(64), digestOf("原始说明"), "更正后的陈述");

        List<String> problems = AmendmentChecks.check(amendment, repository);

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("targetFileSha256")),
                "哈希不符的勘误必须被拒: " + problems);
    }

    @Test
    void amendmentThatTouchesAVerdictIsRefused(@TempDir Path repository) throws Exception {
        Path monitoring = seedMonitoring(repository);
        Path amendment = writeAmendment(
                repository, "/outcome", sha256Of(monitoring), digestOf("FAIL"), "本轮其实是 PASS");

        List<String> problems = AmendmentChecks.check(amendment, repository);

        assertTrue(problems.stream().anyMatch(problem -> problem.contains("判定字段")),
                "把 FAIL 改成 PASS 的勘误必须被拒: " + problems);
    }

    @Test
    void legitimateAmendmentsAreReadableAsOriginalPlusStatement(@TempDir Path repository) throws Exception {
        Path monitoring = seedMonitoring(repository);
        Path amendment = writeAmendment(repository, "/notes", sha256Of(monitoring), digestOf("原始说明"), "原始说明经复算是另一个数字");
        assertEquals(List.of(), AmendmentChecks.check(amendment, repository));

        EffectiveRecords records = EffectiveRecords.of(repository);
        EffectiveRecords.Entry entry = records.find("MON-2001").orElseThrow();

        assertTrue(entry.effectiveField("/notes").contains("原始说明"), entry.effectiveField("/notes"));
        assertTrue(entry.effectiveField("/notes").contains("勘误"), entry.effectiveField("/notes"));
        assertEquals("\"FAIL\"", entry.effectiveField("/outcome"), "判定字段永远取原文");
        assertEquals(List.of("MON-2001 /notes"), records.amendmentTargets());
    }

    private static Path seedMonitoring(Path repository) throws IOException {
        Files.createDirectories(repository.resolve("contracts"));
        Files.createDirectories(repository.resolve("records/round2"));
        Files.createDirectories(repository.resolve("records/round6"));
        Files.createDirectories(repository.resolve("schema/decision"));
        Files.writeString(repository.resolve("schema/decision/amendment.schema.json"),
                Files.readString(REPOSITORY.resolve("schema/decision/amendment.schema.json")));

        Path monitoring = repository.resolve("records/round2/monitoring-2001.json");
        Files.writeString(monitoring, """
                {
                  "recordType": "MONITORING",
                  "recordId": "MON-2001",
                  "round": 2,
                  "notes": "原始说明",
                  "outcome": "FAIL"
                }
                """);
        Files.writeString(repository.resolve("contracts/frozen-files.json"), """
                {
                  "frozenVersion": "1.0.0",
                  "files": [
                    {"path": "records/round2/monitoring-2001.json", "sha256": "%s"}
                  ]
                }
                """.formatted(sha256Of(monitoring)));
        return monitoring;
    }

    private static Path writeAmendment(
            Path repository, String targetPath, String targetFileSha, String originalValueSha, String statement)
            throws IOException {
        Path file = repository.resolve("records/round6/amendment-6001.json");
        Files.writeString(file, """
                {
                  "recordType": "AMENDMENT",
                  "recordId": "AMD-6001",
                  "round": 6,
                  "producer": {"role": "MAIN_AI", "ref": "test"},
                  "targetRecord": "MON-2001",
                  "targetPath": "%s",
                  "targetFileSha256": "%s",
                  "originalValueSha256": "%s",
                  "statement": "%s",
                  "reason": "样本仓库里的勘误回归",
                  "decisionFieldsTouched": false
                }
                """.formatted(targetPath, targetFileSha, originalValueSha, statement));
        return file;
    }

    private static String digestOf(String value) {
        return AmendmentChecks.valueDigest(new com.fasterxml.jackson.databind.ObjectMapper().getNodeFactory()
                .textNode(value));
    }

    /** 与 ContractFreezer 一致：CRLF 归一后取 sha256（Windows 检出依赖这一点）。 */
    private static String sha256Of(Path file) throws IOException {
        byte[] raw = Files.readAllBytes(file);
        String text = new String(raw, StandardCharsets.UTF_8).replace("\r\n", "\n");
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JDK 必须提供 SHA-256", error);
        }
    }
}
