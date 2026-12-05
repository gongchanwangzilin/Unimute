package dev.unimute.decision;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.unimute.contract.ClauseRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 修正指令的 target 上必须认勘误（AMENDMENT），与 evidence 同一条规矩。两个方向各一条用例：
 * <ul>
 *   <li>没有勘误：target 指名的用例已改名 ⇒ 必须报「引用的符号无法解析」；</li>
 *   <li>有勘误：同一条记录（原文一字不动）必须通过。</li>
 * </ul>
 *
 * <p><b>为什么这条判据必须存在</b>：历史记录只增不改，而用例改名是正常事实。少了勘误这条路，
 * 唯一能让老记录过闸的办法就是就地改写它——那正是 2026-12-05 真正发生过的那次事故（#234 为了
 * 指向改名后的用例，直接改了 REJ-2001）。判据放宽的替代方案是「别校验 target」，那等于把
 * 「锚点指向的东西存在吗」这条检查删掉，比修一条读法更糟。
 */
class CorrectionTargetAmendmentTest {

    private static final Path REPOSITORY_ROOT = ClauseRegistry.resolveRepositoryRoot();
    private static final String STALE_TARGET =
            "FabricDeclarationParsingTest#stringArrayDependencyRangeIsALoaderGap";
    private static final String CORRECTED_TARGET =
            "FabricDeclarationParsingTest#stringArrayDependencyRangeIsCarriedAsADisjunction";
    private static final String RECORD_ID = "REJ-9301";
    private static final String RECORD_PATH = "records/r9/rejection-9301.json";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void staleCorrectionTargetIsRejectedWhenNothingAmendsIt(@TempDir Path root) throws IOException {
        Path record = writeSampleRepository(root, false);

        List<String> problems = DecisionRecordValidator.validateIn(root, record).problems();

        assertTrue(
                problems.stream().anyMatch(line -> line.contains("引用的符号无法解析") && line.contains(STALE_TARGET)),
                () -> "改名后的用例名在原文里解析不到时必须报出来（否则这条闸从没生效过）: " + problems);
    }

    @Test
    void amendmentOnTheCorrectionTargetMakesTheSameRecordPass(@TempDir Path root) throws IOException {
        Path record = writeSampleRepository(root, true);

        List<String> problems = DecisionRecordValidator.validateIn(root, record).problems();

        assertFalse(
                problems.stream().anyMatch(line -> line.contains(STALE_TARGET)),
                () -> "原文一字不动，勘误指明了新名字，就不该再按旧名字报错: " + problems);
        assertTrue(problems.isEmpty(), () -> "样本仓库里这条记录应当完全通过: " + problems);
    }

    /** 样本仓库：子集化的 contracts/schema + 一条把 target 指向「已改名用例」的拒绝记录（可选带勘误）。 */
    private static Path writeSampleRepository(Path root, boolean withAmendment) throws IOException {
        Files.createDirectories(root.resolve("contracts"));
        copy("contracts/clauses.json", root);
        copy("contracts/verification-commands.json", root);
        // 整个 schema/ 都要在：记录校验自己会去读 rejection.schema.json，只拷 amendment 那份不够。
        copyTree("schema", root);
        // 记录里点名的两个符号必须在这棵样本树里解析得到，否则「能通过」的那些问题与被测判据无关：
        // 校验器按 repositoryRoot 找源码范围，样本树不拷源码就会把每条引用都判成 UNKNOWN_CLASS。
        copy("src/main/java/dev/unimute/decision/DecisionRecordValidator.java", root);
        copy("src/test/java/dev/unimute/convert/FabricDeclarationParsingTest.java", root);

        Path records = root.resolve("records/r9");
        Files.createDirectories(records);

        ObjectNode record = (ObjectNode) MAPPER.readTree(Files.readString(
                REPOSITORY_ROOT.resolve("src/test/resources/records/m6-valid/rejection-0001.json"),
                StandardCharsets.UTF_8));
        record.put("recordId", RECORD_ID);
        JsonNode corrections = record.get("corrections");
        ((ObjectNode) corrections.get(1)).put("target", STALE_TARGET);
        Path recordFile = records.resolve("rejection-9301.json");
        Files.writeString(recordFile, MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(record) + "\n",
                StandardCharsets.UTF_8);

        String fileSha = sha256(Files.readAllBytes(recordFile));
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("path", RECORD_PATH);
        entry.put("sha256", fileSha);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("frozenVersion", "test");
        manifest.put("files", List.of(entry));
        Files.writeString(root.resolve("contracts/frozen-files.json"), MAPPER.writeValueAsString(manifest),
                StandardCharsets.UTF_8);

        if (withAmendment) {
            JsonNode original = MAPPER.readTree(Files.readAllBytes(recordFile));
            Map<String, Object> amendment = new LinkedHashMap<>();
            amendment.put("recordType", "AMENDMENT");
            amendment.put("recordId", "AMD-9301");
            amendment.put("round", 2);
            amendment.put("producer", Map.of("role", "MAIN_AI", "ref", "CorrectionTargetAmendmentTest"));
            amendment.put("targetRecord", RECORD_ID);
            amendment.put("targetPath", "/corrections/1/target");
            amendment.put("targetFileSha256", fileSha);
            amendment.put("originalValueSha256", AmendmentChecks.valueDigest(original.at("/corrections/1/target")));
            amendment.put("statement", CORRECTED_TARGET);
            amendment.put("reason", "样本：target 指的用例已改名，原记录不动，只在这里更正指向。");
            amendment.put("decisionFieldsTouched", false);
            Files.writeString(records.resolve("amendment-9301.json"), MAPPER.writeValueAsString(amendment),
                    StandardCharsets.UTF_8);
        }
        return recordFile;
    }

    private static void copyTree(String relative, Path root) throws IOException {
        Path source = REPOSITORY_ROOT.resolve(relative);
        try (java.util.stream.Stream<Path> stream = Files.walk(source)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                Path target = root.resolve(REPOSITORY_ROOT.relativize(file).toString().replace('\\', '/'));
                Files.createDirectories(target.getParent());
                Files.copy(file, target);
            }
        }
    }

    private static void copy(String relative, Path root) throws IOException {
        Path target = root.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.copy(REPOSITORY_ROOT.resolve(relative), target);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 没有 SHA-256: " + e.getMessage(), e);
        }
    }
}
