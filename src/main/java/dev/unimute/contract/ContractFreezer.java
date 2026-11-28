package dev.unimute.contract;

import com.fasterxml.jackson.databind.JsonNode;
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
import java.util.Set;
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
    /** 重算链：每次重算追加一条，条目之间用前一条的哈希串联；清单与锚文件同时被手改时会在这里断链。 */
    public static final String CHAIN_PATH = "contracts/frozen-chain.json";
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
        List<String> changedRaw = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        for (Map.Entry<String, String> entry : current.entrySet()) {
            String old = previous.get(entry.getKey());
            if (old == null) {
                added.add(entry.getKey());
            } else if (!old.equals(entry.getValue())) {
                changed.add(entry.getKey() + "（" + old + " → " + entry.getValue() + "）");
                changedRaw.add(entry.getKey());
            }
        }
        for (String path : previous.keySet()) {
            if (!current.containsKey(path)) {
                removed.add(path);
            }
        }

        requireReasonMatchesDiff(reason, added, changedRaw, removed);
        requireNoRecordRewrites(changedRaw, repositoryRoot);

        String manifestVersion = nextVersion(readManifestVersion(repositoryRoot));
        LastChange lastChange = new LastChange(reason.trim(), List.copyOf(added), List.copyOf(changed), List.copyOf(removed));
        List<LastChange> history = new ArrayList<>(readChangeHistory(repositoryRoot));
        history.add(lastChange);
        Path manifest = writeManifest(repositoryRoot, manifestVersion, current, lastChange, history);
        Path anchor = writeAnchor(repositoryRoot, manifest, manifestVersion, lastChange);
        writeChainEntry(repositoryRoot, manifestVersion, manifest, anchor, lastChange);
        return new Outcome(manifest, anchor, List.copyOf(added), List.copyOf(changed), List.copyOf(removed));
    }

    /**
     * 理由必须与本次 diff 对得上：写清「新增 N / 变更 N / 移除 N」三个数字且与实际计算完全一致，
     * 并点名至少一个本次真正变动的路径。
     *
     * <p>这条是为了堵「理由与实际改动无关」：人工复核时用一条与 diff 毫不相干的理由就能把任意篡改洗白。
     * 数字对不上、或理由里一个变更路径都不提，直接拒绝重算。
     */
    static void requireReasonMatchesDiff(
            String reason, List<String> added, List<String> changed, List<String> removed) {
        Map<String, Integer> declared = declaredCounts(reason);
        int[] actual = {added.size(), changed.size(), removed.size()};
        String[] labels = {"新增", "变更", "移除"};
        for (int index = 0; index < labels.length; index++) {
            Integer value = declared.get(labels[index]);
            if (value == null) {
                throw new IllegalArgumentException(
                        "重算理由必须写明「" + labels[index] + " N」，且数量要与本次 diff 一致才可能被核对");
            }
            if (value != actual[index]) {
                throw new IllegalArgumentException("重算理由里的" + labels[index] + "数量与本次 diff 不符：理由写 "
                        + value + "，实际 " + actual[index]);
            }
        }
        if (!added.isEmpty() || !changed.isEmpty() || !removed.isEmpty()) {
            boolean cites = false;
            for (String path : concat(added, changed, removed)) {
                if (reason.contains(path)) {
                    cites = true;
                    break;
                }
            }
            if (!cites) {
                throw new IllegalArgumentException(
                        "重算理由必须点名至少一个本次变动的完整相对路径，否则无法判断理由与改动是否相关");
            }
        }
    }

    /**
     * records/** 只增不改：既有决策记录被就地改写即拒绝重算；唯一例外是该记录被一份 AMEND_RECORD 修正指令点名
     * （勘误走修正指令，不走「重算一次就洗白」）。
     */
    static void requireNoRecordRewrites(List<String> changedPaths, Path repositoryRoot) throws IOException {
        Set<String> amended = amendmentTargets(repositoryRoot);
        List<String> offenders = new ArrayList<>();
        for (String path : changedPaths) {
            if (!path.startsWith("records/")) {
                continue;
            }
            boolean covered = false;
            for (String target : amended) {
                if (target.contains(path)) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                offenders.add(path);
            }
        }
        if (!offenders.isEmpty()) {
            throw new IllegalArgumentException("records/** 只增不改：这些历史记录被就地改写且没有 AMEND_RECORD 修正指令点名它们: "
                    + offenders);
        }
    }

    /**
     * 追加一条重算链记录。条目之间用 {@code previousEntrySha256} 串联：只手改清单与锚文件而不追加链条目，
     * 会让最后一链条目与两个文件对不上，{@code ContractIntegrityTest} 因此能明确报「链断裂」而不是含糊的哈希不一致。
     *
     * <p>诚实边界：能同时伪造整条链的人仍然能过门禁——本地仓库没有可信执行方，这件事无法用代码根除；
     * 这里的目标是让「静默手改」变成「必须伪造整条链」，并在断裂时给出可读结论。
     */
    private static Path writeChainEntry(
            Path repositoryRoot, String version, Path manifest, Path anchor, LastChange lastChange)
            throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        Path chainFile = repositoryRoot.resolve(CHAIN_PATH);
        ObjectNode root;
        ArrayNode entries;
        if (Files.isRegularFile(chainFile)) {
            root = (ObjectNode) JsonSchemaLite.readJson(chainFile);
            entries = (ArrayNode) root.get("entries");
        } else {
            root = mapper.createObjectNode();
            root.put("chainNote", "每次重算追加一条；previousEntrySha256 串联前一条，链断即视为清单被手改。");
            entries = root.putArray("entries");
        }
        String previousEntry = entries.isEmpty()
                ? ""
                : sha256Hex(entryFingerprint(entries.get(entries.size() - 1)));
        ObjectNode entry = entries.addObject();
        entry.put("version", version);
        entry.put("manifestSha256", sha256Hex(Files.readAllBytes(manifest)));
        entry.put("anchorSha256", sha256Hex(Files.readAllBytes(anchor)));
        entry.put("previousEntrySha256", previousEntry);
        entry.put("reason", lastChange.reason());
        Files.writeString(chainFile, toJsonLf(mapper, root) + "\n");
        return chainFile;
    }

    /** 链条目的指纹：只取哈希相关字段，理由文本变化不影响串联。 */
    static byte[] entryFingerprint(com.fasterxml.jackson.databind.JsonNode entry) {
        String text = entry.path("version").asText("")
                + "|" + entry.path("manifestSha256").asText("")
                + "|" + entry.path("anchorSha256").asText("")
                + "|" + entry.path("previousEntrySha256").asText("");
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /** 链校验：返回问题描述（空 = 链完整且与当前清单/锚文件一致）。 */
    public static List<String> chainProblems(Path repositoryRoot) throws IOException {
        List<String> problems = new ArrayList<>();
        Path chainFile = repositoryRoot.resolve(CHAIN_PATH);
        if (!Files.isRegularFile(chainFile)) {
            problems.add("缺少重算链文件 " + CHAIN_PATH + "：清单与锚文件无法证明是一致重算产生的");
            return problems;
        }
        var entries = JsonSchemaLite.readJson(chainFile).path("entries");
        if (entries.isEmpty()) {
            problems.add("重算链为空：至少应有一条重算记录");
            return problems;
        }
        for (int index = 1; index < entries.size(); index++) {
            String expected = sha256Hex(entryFingerprint(entries.get(index - 1)));
            String actual = entries.get(index).path("previousEntrySha256").asText("");
            if (!expected.equals(actual)) {
                problems.add("重算链断裂：第 " + (index + 1) + " 条的 previousEntrySha256 与前一条的指纹不一致"
                        + "（旧 " + expected + "，实际 " + actual + "）——清单或锚文件被手工改动过");
            }
        }
        var last = entries.get(entries.size() - 1);
        Path manifest = repositoryRoot.resolve(MANIFEST_PATH);
        Path anchor = repositoryRoot.resolve(ANCHOR_PATH);
        if (!Files.isRegularFile(manifest) || !Files.isRegularFile(anchor)) {
            problems.add("重算链存在但清单或锚文件缺失");
            return problems;
        }
        String manifestHash = sha256Hex(Files.readAllBytes(manifest));
        String anchorHash = sha256Hex(Files.readAllBytes(anchor));
        if (!last.path("manifestSha256").asText("").equals(manifestHash)) {
            problems.add("重算链断裂：最后一链记录的清单哈希（" + last.path("manifestSha256").asText("")
                    + "）与当前清单（" + manifestHash + "）不一致——清单被手工改动过，没有重新走 freezeContract");
        }
        if (!last.path("anchorSha256").asText("").equals(anchorHash)) {
            problems.add("重算链断裂：最后一链记录的锚文件哈希（" + last.path("anchorSha256").asText("")
                    + "）与当前锚文件（" + anchorHash + "）不一致——锚文件被手工改动过");
        }
        return problems;
    }

    /** 全部 AMEND_RECORD 修正指令点名的记录路径（勘误白名单）。 */
    private static Set<String> amendmentTargets(Path repositoryRoot) throws IOException {
        Set<String> targets = new TreeSet<>();
        Path records = repositoryRoot.resolve("records");
        if (!Files.isDirectory(records)) {
            return targets;
        }
        try (Stream<Path> files = Files.walk(records)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).sorted().toList()) {
                JsonNode record = JsonSchemaLite.readJson(file);
                for (JsonNode correction : record.path("corrections")) {
                    if ("AMEND_RECORD".equals(correction.path("action").asText())) {
                        targets.add(correction.path("target").asText(""));
                    }
                }
            }
        }
        return targets;
    }

    private static Map<String, Integer> declaredCounts(String reason) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("(新增|变更|移除)\\s*(\\d+)").matcher(reason);
        while (matcher.find()) {
            counts.put(matcher.group(1), Integer.parseInt(matcher.group(2)));
        }
        return counts;
    }

    private static List<String> concat(List<String> first, List<String> second, List<String> third) {
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        all.addAll(third);
        return all;
    }

    /** 清单里登记的每个测试文件声明的方法名（升序）。用于把「文件变了」细化成「少/多了哪个测试方法」。 */
    public static Map<String, List<String>> readTestMethods(Path repositoryRoot) throws IOException {
        Map<String, List<String>> methods = new TreeMap<>();
        Path manifest = repositoryRoot.resolve(MANIFEST_PATH);
        if (!Files.isRegularFile(manifest)) {
            return methods;
        }
        var node = JsonSchemaLite.readJson(manifest).path("testMethods");
        node.fieldNames().forEachRemaining(path -> methods.put(path, readTextArray(node.path(path))));
        return methods;
    }

    /** 当前工作树里每个测试文件声明的方法名。 */
    public static Map<String, List<String>> declaredTestMethods(Path repositoryRoot) throws IOException {
        Map<String, List<String>> methods = new TreeMap<>();
        Path root = repositoryRoot.resolve("src/test/java");
        if (!Files.isDirectory(root)) {
            return methods;
        }
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).sorted().toList()) {
                String relative = repositoryRoot.relativize(file).toString().replace('\\', '/');
                methods.put(relative, methodNames(Files.readString(file)));
            }
        }
        return methods;
    }

    /** 从 Java 源码文本里取出声明的方法名（只认形如 {@code void name(} 的声明，够覆盖测试方法）。 */
    static List<String> methodNames(String source) {
        List<String> names = new ArrayList<>();
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("\\b(?:void|boolean|int|long|String)\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\s*\\(")
                        .matcher(source);
        while (matcher.find()) {
            if (!names.contains(matcher.group(1))) {
                names.add(matcher.group(1));
            }
        }
        names.sort(String::compareTo);
        return names;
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

    /** 重算历史：每次重算都追加一条，不覆盖上一次（否则连跑两次就会抹掉前一次的痕迹）。 */
    public static List<LastChange> readChangeHistory(Path repositoryRoot) throws IOException {
        Path manifest = repositoryRoot.resolve(MANIFEST_PATH);
        if (!Files.isRegularFile(manifest)) {
            return List.of();
        }
        List<LastChange> history = new ArrayList<>();
        for (var node : JsonSchemaLite.readJson(manifest).path("changes")) {
            history.add(new LastChange(
                    node.path("reason").asText(""),
                    readTextArray(node.path("added")),
                    readTextArray(node.path("changed")),
                    readTextArray(node.path("removed"))));
        }
        return history;
    }

    private static List<String> readTextArray(com.fasterxml.jackson.databind.JsonNode array) {
        List<String> values = new ArrayList<>();
        for (var node : array) {
            values.add(node.asText());
        }
        return values;
    }

    private static Path writeManifest(
            Path repositoryRoot,
            String version,
            Map<String, String> hashes,
            LastChange lastChange,
            List<LastChange> history)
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
        ArrayNode changes = root.putArray("changes");
        for (LastChange entry : history) {
            ObjectNode item = changes.addObject();
            item.put("reason", entry.reason());
            entry.added().forEach(item.putArray("added")::add);
            entry.changed().forEach(item.putArray("changed")::add);
            entry.removed().forEach(item.putArray("removed")::add);
        }
        ObjectNode testMethods = root.putObject("testMethods");
        for (Map.Entry<String, List<String>> entry : declaredTestMethods(repositoryRoot).entrySet()) {
            entry.getValue().forEach(testMethods.putArray(entry.getKey())::add);
        }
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

    private static Path writeAnchor(
            Path repositoryRoot, Path manifest, String version, LastChange lastChange) throws IOException {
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
        root.put("chainVersion", version);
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
