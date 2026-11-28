package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.decision.AmendmentChecks;
import dev.unimute.decision.DecisionRecordValidator;
import dev.unimute.host.LoadTrace;
import dev.unimute.host.TraceDiffer;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 第九轮：门禁对**自己**的自证。每条用例都在临时仓库里跑真实的 {@link ContractFreezer#freeze}，
 * 不经过任何替身；伪造链条目、删文件、用勘误豁免解析这三种攻击各自被拒。
 */
class GateSelfProofTest {

    @Test
    void forgedChainEntryIsRejectedBecauseItsAnchorIsNotACommit(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);

        var chain = (ObjectNode) JsonSchemaLite.readJson(repo.root.resolve(ContractFreezer.CHAIN_PATH));
        ObjectNode forged = chain.withArray("entries").addObject();
        forged.put("seq", 2);
        forged.put("version", "9.9.9");
        forged.put("scopeBase", "0".repeat(40));
        forged.put("parentCommit", "0".repeat(40));
        forged.put("manifestSha256", "0".repeat(64));
        forged.put("previousEntrySha256", "0".repeat(64));
        forged.putArray("changed").add("records/round2/monitoring-2001.json");
        forged.put("reason", "伪造链条目");
        repo.write(ContractFreezer.CHAIN_PATH, chain.toString());

        List<String> problems = ContractFreezer.chainGitProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("不是提交对象")),
                "锚点不是真实提交必须直接失败: " + problems);
    }

    @Test
    void chainEntryMayNotSmuggleUndeclaredChanges(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);
        repo.commit("freeze");
        repo.write("records/round2/notes.txt", "改了一个没有被任何链条目声明的文件\n");
        repo.commit("undeclared");

        List<String> problems = ContractFreezer.chainGitProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("没有被任何链条目声明")),
                "区间里出现的未声明改动必须被拒: " + problems);
    }

    @Test
    void lastEntryCannotDeclareAnExtraPath(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);
        repo.commit("freeze");

        var chain = (ObjectNode) JsonSchemaLite.readJson(repo.root.resolve(ContractFreezer.CHAIN_PATH));
        var entries = chain.withArray("entries");
        var changed = (ArrayNode) entries.get(entries.size() - 1).get("changed");
        changed.add("src/test/java/dev/unimute/Ghost.java");
        repo.write(ContractFreezer.CHAIN_PATH, chain.toString());

        List<String> problems = ContractFreezer.chainGitProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("声明了区间里没有改动的文件")
                        && problem.contains("Ghost.java")),
                "往末条 changed 里塞路径必须被相等判定挡住: " + problems);
    }

    @Test
    void freezeWithoutCommitIsCaughtByTheHeadBinding(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);

        List<String> problems = ContractFreezer.chainGitProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("与 HEAD 解绑")),
                "重算了却没提交，末条必须与 HEAD 解绑: " + problems);
    }

    @Test
    void firstEntryCannotStartFromACommitThatAlreadyHasAManifest(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);
        repo.commit("freeze");
        repo.freeze(0, 0, 0);
        repo.commit("second freeze");

        var chain = (ObjectNode) JsonSchemaLite.readJson(repo.root.resolve(ContractFreezer.CHAIN_PATH));
        var entries = chain.withArray("entries");
        ObjectNode first = (ObjectNode) entries.get(0);
        first.put("scopeBase", entries.get(1).path("scopeBase").asText());
        first.put("parentCommit", entries.get(1).path("parentCommit").asText());
        repo.write(ContractFreezer.CHAIN_PATH, chain.toString());

        List<String> problems = ContractFreezer.chainGitProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("首条必须从「没有清单」的起点开始")),
                "首条从带清单的提交起算必须被拒: " + problems);
    }

    @Test
    void mergedBranchChangesAreAuditedByTheEndpointDiff(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);
        repo.commit("freeze");
        String defaultBranch = ContractFreezer.gitOutput(repo.root, "rev-parse", "--abbrev-ref", "HEAD")
                .orElseThrow(() -> new IllegalStateException("取不到当前分支"));

        ContractFreezer.gitOutput(repo.root, "checkout", "-q", "-b", "side").orElseThrow();
        repo.write("records/round2/side-notes.json", "{\"recordType\": \"SIDE\"}\n");
        repo.commit("side change");
        ContractFreezer.gitOutput(repo.root, "checkout", "-q", defaultBranch).orElseThrow();
        ContractFreezer.gitOutput(repo.root, "merge", "-q", "--no-ff", "-m", "merge side", "side")
                .orElseThrow(() -> new IllegalStateException("合并失败"));

        List<String> problems = ContractFreezer.chainGitProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("side-notes.json")),
                "merge 引入的受保护改动必须出现在审计里: " + problems);
    }

    @Test
    void declaredPathsMustPassHygieneInBothDirections(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);
        repo.commit("freeze");

        var chain = (ObjectNode) JsonSchemaLite.readJson(repo.root.resolve(ContractFreezer.CHAIN_PATH));
        var entries = chain.withArray("entries");
        var changed = (ArrayNode) entries.get(entries.size() - 1).get("changed");
        changed.add("records//round2/monitoring-2001.json");
        changed.add("/absolute/path.json");
        repo.write(ContractFreezer.CHAIN_PATH, chain.toString());

        List<String> problems = ContractFreezer.chainGitProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("空段")),
                "空段路径必须被拒: " + problems);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("绝对路径")),
                "绝对路径必须被拒: " + problems);
    }

    @Test
    void rewritingAnEarlierEntryBreaksTheChain(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);
        repo.commit("freeze");
        repo.freeze(0, 0, 0);
        repo.commit("second freeze");

        var chain = (ObjectNode) JsonSchemaLite.readJson(repo.root.resolve(ContractFreezer.CHAIN_PATH));
        var entries = chain.withArray("entries");
        var changed = (ArrayNode) entries.get(0).get("changed");
        changed.add("records/round2/monitoring-2001.json");
        repo.write(ContractFreezer.CHAIN_PATH, chain.toString());

        List<String> problems = ContractFreezer.chainProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("previousEntrySha256")),
                "改历史条目必须断链: " + problems);
    }

    @Test
    void recordPathReaddedWithDifferentContentIsRejected(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        String original = "{\"recordType\": \"MONITORING\", \"recordId\": \"MON-2001\", \"outcome\": \"FAIL\"}" + "\n";
        repo.write("records/round2/monitoring-2001.json", original);
        repo.commit("record as FAIL");
        Files.delete(repo.root.resolve("records/round2/monitoring-2001.json"));
        repo.commit("remove the FAIL record");
        repo.write("records/round2/monitoring-2001.json",
                original.replace("FAIL", "PASS"));
        repo.commit("add it back as PASS");

        List<String> problems = ContractFreezer.recordsPathHistoryProblems(repo.root);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("又不同内容加回")
                        || problem.contains("又以不同内容加回")),
                "删掉 FAIL 再加回 PASS 必须被路径级历史规则挡住: " + problems);
    }

    @Test
    void deletingAProtectedFileNeedsARemovalRecord(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.commit("baseline");
        repo.freeze(4, 0, 0);
        String registered = hashOfManifestEntry(repo.root, "src/test/java/dev/unimute/SampleTest.java");
        repo.commit("freeze");

        Files.delete(repo.root.resolve("src/test/java/dev/unimute/SampleTest.java"));
        IllegalArgumentException refused = assertThrows(
                IllegalArgumentException.class, () -> repo.freeze(0, 0, 1));
        assertTrue(refused.getMessage().contains("删除声明"), refused.getMessage());

        repo.write("records/round9/removal-9001.json", """
                {
                  "recordType": "REMOVAL",
                  "recordId": "REM-9001",
                  "removed": [
                    {"path": "src/test/java/dev/unimute/SampleTest.java", "sha256": "%s", "reason": "样本仓库里的删除声明：删除 src/test/java/dev/unimute/SampleTest.java"}
                  ]
                }
                """.formatted(registered));
        ContractFreezer.Outcome outcome = repo.freeze(1, 0, 1);
        assertEquals(List.of("src/test/java/dev/unimute/SampleTest.java"), outcome.removed());
    }

    @Test
    void amendmentCannotExemptEvidenceParsing(@TempDir Path repository) throws Exception {
        TempRepo repo = TempRepo.create(repository);
        repo.write("records/round2/rejection-2002.json", """
                {
                  "recordType": "REJECTION",
                  "recordId": "REJ-2002",
                  "round": 2,
                  "phase": "样本",
                  "producer": {"role": "MAIN_AI", "ref": "test"},
                  "artifact": {"kind": "RECORD", "ref": "records/round2/monitoring-2001.json",
                               "paths": ["records/round2/monitoring-2001.json"]},
                  "clauses": ["CLS-012"],
                  "defectSummary": "样本：证据指向一个不存在的符号 dev.unimute.Ghost#nothing",
                  "evidence": [{"kind": "TEST_FAILURE", "ref": "dev.unimute.Ghost#nothing", "observation": "样本证据：该类已删除，原引用无法复核"}],
                  "corrections": [{"action": "FIX_CODE", "commandId": "gradle.test",
                                   "target": "src/test/java/dev/unimute/SampleTest.java", "expectation": "样本修正指令必须足够长以通过校验"}],
                  "disposition": "REJECTED"
                }
                """);
        repo.commit("sample rejection");
        repo.freeze(5, 0, 0);
        repo.commit("freeze");

        String registeredSha = hashOfManifestEntry(repo.root, "records/round2/rejection-2002.json");
        String valueSha = AmendmentChecks.valueDigest(
                new ObjectMapper().getNodeFactory().textNode("dev.unimute.Ghost#nothing"));

        repo.write("records/round6/amendment-9001.json", amendment(registeredSha, valueSha, ""));
        List<String> withoutReplacement = AmendmentChecks.check(
                repo.root.resolve("records/round6/amendment-9001.json"), repo.root);
        assertTrue(withoutReplacement.stream().anyMatch(problem -> problem.contains("replacementRef")),
                "证据勘误必须给出替代引用: " + withoutReplacement);

        repo.write("records/round6/amendment-9001.json",
                amendment(registeredSha, valueSha, "src/test/java/dev/unimute/Ghost.java"));
        List<String> problems = DecisionRecordValidator.validateIn(
                        repo.root, repo.root.resolve("records/round2/rejection-2002.json"))
                .problems();
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("替代引用也无法解析")),
                "替代引用解析不过就必须失败，勘误不能豁免解析: " + problems);

        repo.write("records/round6/amendment-9001.json",
                amendment(registeredSha, valueSha, "src/test/java/dev/unimute/SampleTest.java"));
        List<String> fixed = DecisionRecordValidator.validateIn(
                        repo.root, repo.root.resolve("records/round2/rejection-2002.json"))
                .problems();
        assertTrue(fixed.stream().noneMatch(problem -> problem.contains("evidence 第 1 项")),
                "替代引用可解析时原证据不再算失败: " + fixed);
    }

    @Test
    void gateImplementationItselfIsFrozen() throws IOException {
        Path repository = ClauseRegistry.resolveRepositoryRoot();
        JsonNode manifest = JsonSchemaLite.readJson(repository.resolve(ContractFreezer.MANIFEST_PATH));
        List<String> covered = new java.util.ArrayList<>();
        manifest.path("files").forEach(entry -> covered.add(entry.path("path").asText()));

        for (String required : List.of(
                "build.gradle",
                "src/main/java/dev/unimute/contract/ContractFreezer.java",
                "src/main/java/dev/unimute/contract/ContractFreezerMain.java",
                "src/test/java/dev/unimute/contract/ContractIntegrityTest.java",
                "src/main/java/dev/unimute/decision/AmendmentChecks.java",
                "src/main/java/dev/unimute/decision/EffectiveRecords.java")) {
            assertTrue(covered.contains(required), "门禁实现必须在冻结清单里: " + required);
        }
        assertTrue(Files.isRegularFile(repository.resolve(ContractFreezer.CHAIN_PATH)),
                "重算链文件必须存在（它无法登记自己的哈希，完整性由串联与 git 锚定负责）");
        assertEquals(List.of(), ContractFreezer.chainProblems(repository));
    }

    @Test
    void traceVersionDifferenceIsReportedFirst() {
        LoadTrace left = new LoadTrace("1", List.of("DISCOVER"), List.of(), List.of(), List.of(), List.of());
        LoadTrace right = new LoadTrace("2", List.of("DISCOVER"), List.of(), List.of(), List.of(), List.of());

        TraceDiffer.Divergence divergence = TraceDiffer.firstDivergence(left, right).orElseThrow();

        assertEquals("traceVersion", divergence.section());
        assertEquals("1", divergence.expected());
        assertEquals("2", divergence.actual());
    }

    private static String amendment(String fileSha, String valueSha, String replacementRef) {
        ObjectNode node = new ObjectMapper().createObjectNode();
        node.put("recordType", "AMENDMENT");
        node.put("recordId", "AMD-9001");
        node.put("round", 9);
        node.putObject("producer").put("role", "MAIN_AI").put("ref", "test");
        node.put("targetRecord", "REJ-2002");
        node.put("targetPath", "/evidence/0/ref");
        node.put("targetFileSha256", fileSha);
        node.put("originalValueSha256", valueSha);
        node.put("statement", "证据引用的类已不存在，改为可解析的用例");
        node.put("reason", "临时探针不入库，引用无法复核");
        node.put("decisionFieldsTouched", false);
        if (!replacementRef.isEmpty()) {
            node.put("replacementRef", replacementRef);
        }
        return node.toString();
    }

    private static String hashOfManifestEntry(Path repository, String path) throws IOException {
        JsonNode manifest = JsonSchemaLite.readJson(repository.resolve(ContractFreezer.MANIFEST_PATH));
        for (JsonNode entry : manifest.path("files")) {
            if (path.equals(entry.path("path").asText())) {
                return entry.path("sha256").asText();
            }
        }
        throw new IllegalStateException("清单里没有登记: " + path);
    }

    /** 最小但真实的仓库骨架 + git 历史：重算链必须能锚定。 */
    private static final class TempRepo {

        private final Path root;

        private TempRepo(Path root) {
            this.root = root;
        }

        static TempRepo create(Path root) throws IOException {
            TempRepo repo = new TempRepo(root);
            Files.createDirectories(root);
            ContractFreezer.gitOutput(root, "init", "-q")
                    .orElseThrow(() -> new IllegalStateException("git init 失败"));
            repo.write("contracts/clauses.json", """
                    {
                      "registryVersion": "1",
                      "clauses": [
                        {
                          "id": "CLS-012",
                          "title": "记录必须可追溯",
                          "statement": "记录里的每个结论都要能被复核。",
                          "enforcedBy": [{"kind": "TEST", "ref": "dev.unimute.SampleTest#sampleCase"}]
                        }
                      ]
                    }
                    """);
            repo.write("contracts/verification-commands.json", "{\"commands\": []}\n");
            repo.write("src/test/java/dev/unimute/SampleTest.java", """
                    package dev.unimute;

                    class SampleTest {
                        void sampleCase() {}
                    }
                    """);
            repo.write("contracts/verification-commands.json",
                    Files.readString(ClauseRegistry.resolveRepositoryRoot()
                            .resolve("contracts/verification-commands.json")));
            for (String schema : List.of("amendment", "rejection", "monitoring", "regeneration")) {
                repo.write("schema/decision/" + schema + ".schema.json",
                        Files.readString(ClauseRegistry.resolveRepositoryRoot()
                                .resolve("schema/decision/" + schema + ".schema.json")));
            }
            repo.write("records/round2/monitoring-2001.json", """
                    {
                      "recordType": "MONITORING",
                      "recordId": "MON-2001",
                      "round": 2,
                      "outcome": "FAIL",
                      "violations": [{"artifactRef": "src/test/java/dev/unimute/SampleTest.java",
                                      "clause": "CLS-012", "detail": "样本违规"}]
                    }
                    """);
            return repo;
        }

        void write(String relative, String content) throws IOException {
            Path target = root.resolve(relative);
            Files.createDirectories(target.getParent());
            Files.writeString(target, content, StandardCharsets.UTF_8);
        }

        void commit(String message) {
            ContractFreezer.gitOutput(root, "add", "-A")
                    .orElseThrow(() -> new IllegalStateException("git add 失败"));
            ContractFreezer.gitOutput(root, "commit", "-m", message)
                    .orElseThrow(() -> new IllegalStateException("git commit 失败"));
        }

        /**
         * 真实重算。数量先按调用方的估计，门禁报出实际值后按实际值重来一次——
         * 样本仓库里「清单自己引用的链文件也会变」这类细节不该由用例手算。
         */
        ContractFreezer.Outcome freeze(int added, int changed, int removed) throws IOException {
            int[] counts = {added, changed, removed};
            IllegalArgumentException last = null;
            for (int attempt = 0; attempt < 4; attempt++) {
                try {
                    return ContractFreezer.freeze(root, reason(counts[0], counts[1], counts[2]));
                } catch (IllegalArgumentException refused) {
                    last = refused;
                    java.util.regex.Matcher matcher = java.util.regex.Pattern
                            .compile("理由里的(新增|变更|移除)数量与本次 diff 不符：理由写 [0-9]+，实际 ([0-9]+)")
                            .matcher(refused.getMessage());
                    if (!matcher.find()) {
                        throw refused;
                    }
                    switch (matcher.group(1)) {
                        case "新增" -> counts[0] = Integer.parseInt(matcher.group(2));
                        case "变更" -> counts[1] = Integer.parseInt(matcher.group(2));
                        default -> counts[2] = Integer.parseInt(matcher.group(2));
                    }
                }
            }
            throw last == null ? new IllegalStateException("重算未产生结果") : last;
        }

        private static String reason(int added, int changed, int removed) {
            return "CLS-012 归档：新增 %d 项、变更 %d 项、移除 %d 项——样本仓库里的重算，涉及 records/round2/monitoring-2001.json、src/test/java/dev/unimute/SampleTest.java 与 contracts/frozen-chain.json"
                    .formatted(added, changed, removed);
        }
    }
}
