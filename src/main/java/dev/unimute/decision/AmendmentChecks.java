package dev.unimute.decision;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

/**
 * 勘误记录（{@code recordType: "AMENDMENT"}）的可执行校验。
 *
 * <p>三条硬校验，缺一条就退化成「事后自我圆场」：
 * <ol>
 *   <li>{@code targetFileSha256} 必须等于契约冻结清单里该文件的原始哈希——证明勘误针对的是**已冻结的原文**，
 *       而不是先改文件再补一条说明；</li>
 *   <li>{@code targetPath} 必须在原文里解析得到——指向不存在的字段等于什么都没更正；</li>
 *   <li>{@code originalValueSha256} 必须等于该路径原值的哈希——防止「原文已被改过，勘误却按旧值书写」。</li>
 * </ol>
 *
 * <p>另外，判定字段不可被勘误覆盖（{@link #DECISION_PATHS}）：outcome、items[].verdict、violations
 * 决定一轮是否通过，勘误只能补充说明，不能把它们改成通过或清空（CLS-023）。
 */
public final class AmendmentChecks {

    public static final String SCHEMA_PATH = "schema/decision/amendment.schema.json";

    /** 判定字段的 JSON Pointer 前缀：勘误落在这些位置上一律非法。 */
    private static final List<String> DECISION_PATHS = List.of("/outcome", "/violations", "/items");

    private AmendmentChecks() {}

    /** 校验一条勘误记录；返回问题列表，空表示合法。 */
    public static List<String> check(Path amendmentFile, Path repositoryRoot) throws IOException {
        JsonNode amendment = JsonSchemaLite.readJson(amendmentFile);
        List<String> problems = new ArrayList<>();

        Path schemaFile = repositoryRoot.resolve(SCHEMA_PATH);
        problems.addAll(JsonSchemaLite.validate(schemaFile, amendment));

        String targetRecord = amendment.path("targetRecord").asText("");
        String targetPath = amendment.path("targetPath").asText("");
        String declaredFileSha = amendment.path("targetFileSha256").asText("");
        String declaredValueSha = amendment.path("originalValueSha256").asText("");

        if (targetRecord.startsWith("AMD-")) {
            problems.add("禁止 AMD → AMD 链：勘误只能更正原始记录（MON/REJ/REG），更正一条勘误本身必须改原文或另立记录");
        }
        if (targetPath.startsWith("/evidence/")
                && amendment.path("replacementRef").asText("").isBlank()
                && !siblingSuppliesReplacement(repositoryRoot, targetRecord, targetPath)) {
            problems.add("更正证据引用时必须给出 replacementRef：勘误不豁免解析，替代引用本身也要能被解析");
        }
        if (isDecisionPath(targetPath)) {
            problems.add("勘误不得指向判定字段（outcome / items[].verdict / violations），只能补充说明: " + targetPath);
        }
        if (!amendment.path("decisionFieldsTouched").isBoolean()
                || amendment.path("decisionFieldsTouched").asBoolean(true)) {
            problems.add("decisionFieldsTouched 必须显式为 false：勘误不允许触碰判定字段");
        }

        Optional<Path> targetFile = locateRecord(repositoryRoot, targetRecord);
        if (targetFile.isEmpty()) {
            problems.add("targetRecord " + targetRecord + " 在 records/ 下找不到对应记录文件");
            return List.copyOf(problems);
        }
        Path file = targetFile.get();
        String relative = repositoryRoot.relativize(file).toString().replace('\\', '/');
        String registeredSha = registeredHash(repositoryRoot, relative).orElse("");
        if (registeredSha.isEmpty()) {
            problems.add("目标记录未在契约冻结清单里登记: " + relative + "（未冻结的记录没有「原文」可言）");
        } else if (!registeredSha.equals(declaredFileSha)) {
            problems.add("targetFileSha256 与冻结清单登记的原始哈希不符：清单记录 " + registeredSha
                    + "，勘误声明 " + declaredFileSha + "——被更正的必须是已冻结的原文");
        }

        JsonNode original = JsonSchemaLite.readJson(file);
        Optional<JsonNode> value = resolve(original, targetPath);
        if (value.isEmpty()) {
            problems.add("targetPath 在目标记录里解析不到: " + targetPath);
        } else if (!valueDigest(value.get()).equals(declaredValueSha)) {
            problems.add("originalValueSha256 与 targetPath 处的原值不符：原文实际是 "
                    + valueDigest(value.get()) + "，勘误声明 " + declaredValueSha);
        }
        return List.copyOf(problems);
    }

    /** 指向某条记录的勘误（按 recordId 关联），供校验器判断证据里哪些位置已被更正。 */
    public static List<JsonNode> amendmentsFor(Path repositoryRoot, String recordId) throws IOException {
        Path records = repositoryRoot.resolve("records");
        if (!Files.isDirectory(records) || recordId.isEmpty()) {
            return List.of();
        }
        List<Path> files = new ArrayList<>();
        try (var walk = Files.walk(records)) {
            walk.filter(path -> path.toString().endsWith(".json")).sorted().forEach(files::add);
        }
        List<JsonNode> matched = new ArrayList<>();
        for (Path file : files) {
            JsonNode record = JsonSchemaLite.readJson(file);
            if ("AMENDMENT".equals(record.path("recordType").asText())
                    && recordId.equals(record.path("targetRecord").asText(""))) {
                matched.add(record);
            }
        }
        return List.copyOf(matched);
    }

    /** 同一记录同一指针上是否另有勘误给出了可解析的替代引用。 */
    private static boolean siblingSuppliesReplacement(Path repositoryRoot, String targetRecord, String targetPath)
            throws IOException {
        for (JsonNode sibling : amendmentsFor(repositoryRoot, targetRecord)) {
            if (targetPath.equals(sibling.path("targetPath").asText())
                    && !sibling.path("replacementRef").asText("").isBlank()) {
                return true;
            }
        }
        return false;
    }

    /** 判定字段：outcome、整个 violations、整个 items（含 items[].verdict）都算。 */
    public static boolean isDecisionPath(String pointer) {
        for (String prefix : DECISION_PATHS) {
            if (pointer.equals(prefix) || pointer.startsWith(prefix + "/")) {
                return true;
            }
        }
        return false;
    }

    /** JSON Pointer 解析；不存在或语法不认识时返回空（不返回 null，调用方必须处理这个分支）。 */
    public static Optional<JsonNode> resolve(JsonNode root, String pointer) {
        if (!pointer.startsWith("/")) {
            return Optional.empty();
        }
        JsonNode current = root;
        for (String rawToken : pointer.substring(1).split("/", -1)) {
            String token = rawToken.replace("~1", "/").replace("~0", "~");
            if (current.isArray()) {
                // 数组下标只接受十进制数字且长度受限：先判形态再解析，Integer.parseInt 因此不会抛异常。
                if (!token.matches("[0-9]{1,9}")) {
                    return Optional.empty();
                }
                int index = Integer.parseInt(token);
                if (index >= current.size()) {
                    return Optional.empty();
                }
                current = current.get(index);
                continue;
            }
            if (!current.isObject() || !current.has(token)) {
                return Optional.empty();
            }
            current = current.get(token);
        }
        return Optional.of(current);
    }

    /** 原值哈希：值的紧凑 JSON 文本的 sha256（字符串值即带引号的值本身）。 */
    public static String valueDigest(JsonNode value) {
        return sha256(value.toString());
    }

    static Optional<String> registeredHash(Path repositoryRoot, String relativePath) throws IOException {
        Path manifest = repositoryRoot.resolve("contracts/frozen-files.json");
        if (!Files.isRegularFile(manifest)) {
            return Optional.empty();
        }
        JsonNode root = JsonSchemaLite.readJson(manifest);
        for (JsonNode entry : root.path("files")) {
            if (relativePath.equals(entry.path("path").asText())) {
                return Optional.of(entry.path("sha256").asText(""));
            }
        }
        return Optional.empty();
    }

    private static Optional<Path> locateRecord(Path repositoryRoot, String recordId) throws IOException {
        Path records = repositoryRoot.resolve("records");
        if (!Files.isDirectory(records)) {
            return Optional.empty();
        }
        List<Path> files = new ArrayList<>();
        try (var walk = Files.walk(records)) {
            walk.filter(path -> path.toString().endsWith(".json")).sorted().forEach(files::add);
        }
        for (Path file : files) {
            if (recordId.equals(JsonSchemaLite.readJson(file).path("recordId").asText(""))) {
                return Optional.of(file);
            }
        }
        return Optional.empty();
    }

    private static String sha256(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("JDK 必须提供 SHA-256", error);
        }
    }
}
