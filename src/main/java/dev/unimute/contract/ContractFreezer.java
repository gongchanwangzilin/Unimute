package dev.unimute.contract;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.schema.JsonSchemaLite;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * 契约冻结清单的生成器：主 AI 修改契约后运行它，把新哈希写回清单与锚文件。
 *
 * <p>为什么需要锚文件：清单本身不可能登记自己的哈希（自引用）。因此清单的哈希写进
 * {@code contracts/frozen-files.anchor.json}，由 {@code ContractIntegrityTest} 校验。
 * 篡改清单（例如删掉一条再改对应文件）必须同时改锚文件，两次改动都会出现在 diff 里——
 * 这就是本机制的边界，也是它必须被人工复核的原因。
 */
public final class ContractFreezer {

    /** 需要纳入冻结的路径：契约本体 + 第一轮以来的全部测试与样本。 */
    public static final List<String> ROOTS = List.of(
            "schema", "contracts/clauses.json", "contracts/verification-commands.json", "src/test", "records");

    public static final String MANIFEST_PATH = "contracts/frozen-files.json";
    public static final String ANCHOR_PATH = "contracts/frozen-files.anchor.json";
    public static final String NOTE =
            "契约冻结清单：内容哈希比对由 ContractIntegrityTest 执行，清单自身的哈希记录在 frozen-files.anchor.json。"
            + "子 AI 对任何条目的改动都会导致构建失败；主 AI 修改契约必须运行 ./gradlew freezeContract 并在决策记录中留下理由。"
            + "schema/ 与 contracts/ 下的新增文件同样受覆盖率检查约束。";

    public record Outcome(
            Path manifest, Path anchor, List<String> added, List<String> changed, List<String> removed) {
        public boolean clean() {
            return added.isEmpty() && changed.isEmpty() && removed.isEmpty();
        }
    }

    private ContractFreezer() {}

    /**
     * 重新计算并写入清单与锚文件，返回与旧清单的差异，便于在提交说明里写清改了什么。
     *
     * <p>必须给出重算理由，且理由写进清单本身（{@code lastChange}）：本仓库无法校验"是谁在跑这条命令"，
     * 所以目标不是阻止重算，而是让重算**不可能静默**——每一次重算都在清单里留下理由、时间无关的增删改清单，
     * 供人工复核。空理由直接拒绝执行。
     */
    public static Outcome freeze(Path repositoryRoot, String reason) throws IOException {
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException(
                    "重算冻结清单必须给出理由（-PcontractChangeReason=\"...\"）：空理由会让重算变成静默绕过门禁的手段");
        }
        List<String> reasonProblems = reasonProblems(repositoryRoot, reason);
        if (!reasonProblems.isEmpty()) {
            throw new IllegalArgumentException("重算理由不合格，拒绝重算: " + reasonProblems);
        }
        Map<String, String> previous = readManifest(repositoryRoot);
        Map<String, String> current = hashTree(repositoryRoot);

        List<String> added = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        for (Map.Entry<String, String> entry : current.entrySet()) {
            String old = previous.get(entry.getKey());
            if (old == null) {
                added.add(entry.getKey());
            } else if (!old.equals(entry.getValue())) {
                changed.add(entry.getKey() + "（" + old + " → " + entry.getValue() + "）");
            }
        }
        for (String path : previous.keySet()) {
            if (!current.containsKey(path)) {
                removed.add(path);
            }
        }

        String manifestVersion = nextVersion(readManifestVersion(repositoryRoot));
        LastChange lastChange = new LastChange(reason.trim(), List.copyOf(added), List.copyOf(changed), List.copyOf(removed));
        Path manifest = writeManifest(repositoryRoot, manifestVersion, current, lastChange);
        Path anchor = writeAnchor(repositoryRoot, manifest);
        return new Outcome(manifest, anchor, List.copyOf(added), List.copyOf(changed), List.copyOf(removed));
    }

    /** 清单登记的路径 → 哈希。 */
    public static Map<String, String> readManifest(Path repositoryRoot) throws IOException {
        Path manifest = repositoryRoot.resolve(MANIFEST_PATH);
        Map<String, String> hashes = new LinkedHashMap<>();
        if (!Files.isRegularFile(manifest)) {
            return hashes;
        }
        for (var entry : JsonSchemaLite.readJson(manifest).get("files")) {
            hashes.put(entry.get("path").asText(), entry.get("sha256").asText());
        }
        return hashes;
    }

    public static String sha256Hex(byte[] content) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(normalizeLineEndings(content)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("运行环境缺少 SHA-256", e);
        }
    }

    /**
     * 换行符规范化：冻结与校验两侧都按 LF 计算哈希，清单因此与检出形态无关。
     *
     * <p>只规范化文本内容（不含 NUL 字节）；二进制条目按原字节比对，避免把「换行符差异」与「内容差异」
     * 混成同一类。这条规则是为了让 Windows 检出（core.autocrlf=true 会覆盖 .gitattributes 的 eol=lf）
     * 与 Linux/CI 得到同一结论，而不是允许契约文件被改写。
     */
    private static byte[] normalizeLineEndings(byte[] content) {
        for (byte value : content) {
            if (value == 0) {
                return content;
            }
        }
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream(content.length);
        for (int index = 0; index < content.length; index++) {
            byte value = content[index];
            if (value == '\r' && index + 1 < content.length && content[index + 1] == '\n') {
                continue;
            }
            buffer.write(value);
        }
        return buffer.toByteArray();
    }

    private static Map<String, String> hashTree(Path repositoryRoot) throws IOException {
        Map<String, String> hashes = new TreeMap<>();
        for (String root : ROOTS) {
            Path absolute = repositoryRoot.resolve(root);
            for (Path file : filesUnder(absolute)) {
                String relative = repositoryRoot.relativize(file).toString().replace('\\', '/');
                hashes.put(relative, sha256Hex(Files.readAllBytes(file)));
            }
        }
        return hashes;
    }

    private static List<Path> filesUnder(Path root) throws IOException {
        if (Files.isRegularFile(root)) {
            return List.of(root);
        }
        if (!Files.isDirectory(root)) {
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(path -> !path.toString().contains("build" + java.io.File.separator))
                    .filter(ContractFreezer::isFreezable)
                    .sorted()
                    .toList();
        }
    }

    private static boolean isFreezable(Path path) {
        String name = path.getFileName().toString();
        return name.endsWith(".java")
                || name.endsWith(".json")
                || name.endsWith(".toml")
                || name.endsWith(".md")
                || name.endsWith(".txt");
    }

    private static String readManifestVersion(Path repositoryRoot) throws IOException {
        Path manifest = repositoryRoot.resolve(MANIFEST_PATH);
        if (!Files.isRegularFile(manifest)) {
            return "1.0.0";
        }
        return JsonSchemaLite.readJson(manifest).path("frozenVersion").asText("1.0.0");
    }

    /** 小版本递增：冻结清单的每次变更都可追溯。 */
    private static String nextVersion(String version) {
        String[] parts = version.split("\\.");
        if (parts.length < 3) {
            return "1.0.0";
        }
        int patch = Integer.parseInt(parts[2]) + 1;
        return parts[0] + "." + parts[1] + "." + patch;
    }

    /** 无信息理由：出现即视为没写理由，直接拒绝重算。 */
    private static final List<String> VAGUE_REASON_PHRASES =
            List.of("例行", "常规", "无信息", "随便", "例行更新", "misc", "update", "fix", "临时");

    /**
     * 重算理由的合法性问题（空 = 合法）。要求三件事，缺一不可：
     *
     * <ol>
     *   <li>写明增删改数量（出现 {@code 新增 N} / {@code 变更 N} / {@code 移除 N} 之一）；</li>
     *   <li>点名受影响的契约条款（至少一个 {@code CLS-NNN}，且该条款必须已在 clauses.json 注册）；</li>
     *   <li>不含「例行/常规/update」这类无信息措辞，且长度足够。</li>
     * </ol>
     *
     * <p>这三条都是可机读的，所以它们不是风格建议，而是门禁：理由写不清就不许重算。
     */
    public static List<String> reasonProblems(Path repositoryRoot, String reason) throws IOException {
        List<String> problems = new ArrayList<>();
        String text = reason == null ? "" : reason.strip();
        if (text.isEmpty()) {
            problems.add("重算理由为空");
            return problems;
        }
        if (text.length() < 20) {
            problems.add("重算理由过短（需 ≥ 20 字符），无法说明为什么必须重算: \"" + text + "\"");
        }
        boolean hasCounts = text.matches(".*(新增|变更|移除|删除)\\s*\\d+.*");
        if (!hasCounts) {
            problems.add("重算理由必须写出增删改数量（例如「新增 3 项、变更 1 项」），否则无法核对本次改了什么: \"" + text + "\"");
        }
        java.util.regex.Matcher clause = java.util.regex.Pattern.compile("CLS-\\d{3}").matcher(text);
        List<String> cited = new ArrayList<>();
        while (clause.find()) {
            cited.add(clause.group());
        }
        if (cited.isEmpty()) {
            problems.add("重算理由必须点名受影响的契约条款（CLS-NNN），否则不知道哪条契约被动过: \"" + text + "\"");
        } else {
            dev.unimute.contract.ClauseRegistry registry = ClauseRegistry.forRepository(repositoryRoot);
            for (String clauseId : cited) {
                if (registry.find(clauseId).isEmpty()) {
                    problems.add("重算理由引用了不存在的契约条款: " + clauseId);
                }
            }
        }
        for (String vague : VAGUE_REASON_PHRASES) {
            if (text.contains(vague)) {
                problems.add("重算理由含无信息措辞「" + vague + "」，属于「例行更新」式的空理由: \"" + text + "\"");
            }
        }
        return problems;
    }

    /** 最近一次重算的自述：谁都没法验证，但必须留下可复核的文字与清单。 */
    public record LastChange(String reason, List<String> added, List<String> changed, List<String> removed) {}

    /** 清单里登记的最近一次重算理由；空列表表示清单还没带自述（旧清单形态）。 */
    public static List<String> readLastChangeReason(Path repositoryRoot) throws IOException {
        Path manifest = repositoryRoot.resolve(MANIFEST_PATH);
        if (!Files.isRegularFile(manifest)) {
            return List.of();
        }
        JsonSchemaLite.readJson(manifest);
        var node = JsonSchemaLite.readJson(manifest).path("lastChange").path("reason");
        return node.isTextual() && !node.asText().isBlank() ? List.of(node.asText()) : List.of();
    }

    private static Path writeManifest(
            Path repositoryRoot, String version, Map<String, String> hashes, LastChange lastChange)
            throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode root = mapper.createObjectNode();
        root.put("frozenVersion", version);
        root.put("note", NOTE);
        ArrayNode roots = root.putArray("roots");
        ROOTS.forEach(roots::add);
        ObjectNode change = root.putObject("lastChange");
        change.put("reason", lastChange.reason());
        lastChange.added().forEach(change.putArray("added")::add);
        lastChange.changed().forEach(change.putArray("changed")::add);
        lastChange.removed().forEach(change.putArray("removed")::add);
        ArrayNode files = root.putArray("files");
        new TreeSet<>(hashes.keySet()).forEach(path -> {
            ObjectNode entry = files.addObject();
            entry.put("path", path);
            entry.put("sha256", hashes.get(path));
        });
        Path manifest = repositoryRoot.resolve(MANIFEST_PATH);
        Files.createDirectories(manifest.getParent());
        Files.writeString(manifest, toJsonLf(mapper, root) + "\n");
        return manifest;
    }

    private static Path writeAnchor(Path repositoryRoot, Path manifest) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode root = mapper.createObjectNode();
        root.put("algorithm", "sha256");
        root.put("path", MANIFEST_PATH);
        root.put("sha256", sha256Hex(Files.readAllBytes(manifest)));
        root.put(
                "note",
                "清单自身的哈希（清单无法登记自己）。改清单必须同时改本文件，两次改动都会出现在 diff 中——本机制要求人工复核这一对改动。"
                        + "lastChangeReason 是本次重算理由的副本：只改清单里的理由会让两侧不一致。");
        root.put("lastChangeReason", readLastChangeReason(repositoryRoot).stream().findFirst().orElse(""));
        Path anchor = repositoryRoot.resolve(ANCHOR_PATH);
        Files.writeString(anchor, toJsonLf(mapper, root) + "\n");
        return anchor;
    }

    static String describe(Outcome outcome) {
        StringBuilder report = new StringBuilder();
        report.append("manifest: ").append(outcome.manifest()).append(System.lineSeparator());
        report.append("anchor:   ").append(outcome.anchor()).append(System.lineSeparator());
        report.append("新增 ").append(outcome.added().size()).append(" 项");
        report.append("、变更 ").append(outcome.changed().size()).append(" 项");
        report.append("、移除 ").append(outcome.removed().size()).append(" 项");
        if (!outcome.clean()) {
            outcome.added().forEach(path -> report.append(System.lineSeparator()).append("  + ").append(path));
            outcome.changed().forEach(entry -> report.append(System.lineSeparator()).append("  ~ ").append(entry));
            outcome.removed().forEach(path -> report.append(System.lineSeparator()).append("  - ").append(path));
        }
        return report.toString();
    }

    /** 统一用 LF 落盘：清单与锚文件在任何平台都必须逐字节一致，否则同一仓库在不同系统上会算出不同哈希。 */
    private static String toJsonLf(ObjectMapper mapper, ObjectNode root) {
        try {
            // 去掉 CR：清单与锚文件在任何平台都必须逐字节一致
            return mapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(root)
                    .replace(String.valueOf((char) 13), "");
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("无法序列化冻结清单", e);
        }
    }

    /** 供测试与工具使用：按 UTF-8 读文本。 */
    static String readText(Path path) throws IOException {
        return Files.readString(path, StandardCharsets.UTF_8);
    }
}
