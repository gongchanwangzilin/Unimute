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
import java.util.Optional;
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
    /**
     * 冻结范围。除了契约本体与既有测试，还包含**门禁自己的实现**：`build.gradle`、`contract/`、`AmendmentChecks`、
     * `EffectiveRecords`——注释掉两行输入声明也要先过门禁（第九轮 F5）。
     *
     * <p>重算链文件不在这里：它每次重算都会追加一条记录，无法登记自己的哈希（与清单、锚文件同样的自指问题）。
     * 它的完整性由两处保证——条目自身的串联哈希，以及 {@link #chainGitProblems} 的 git 锚定。
     */
    public static final List<String> ROOTS = List.of(
            "schema",
            "contracts/clauses.json",
            "contracts/verification-commands.json",
            "build.gradle",
            "src/main/java/dev/unimute/contract",
            "src/main/java/dev/unimute/decision/AmendmentChecks.java",
            "src/main/java/dev/unimute/decision/EffectiveRecords.java",
            "src/test",
            "records");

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
        requireNoRecordRewrites(changedRaw);
        requireRemovalDeclarations(repositoryRoot, removed, added, previous);
        String head = gitOutput(repositoryRoot, "rev-parse", "HEAD")
                .orElseThrow(() -> new IllegalArgumentException(
                        "重算必须在 git 仓库里运行：重算链要锚定到提交历史，否则链可以凭空伪造"));

        String manifestVersion = nextVersion(readManifestVersion(repositoryRoot));
        LastChange lastChange = new LastChange(reason.trim(), List.copyOf(added), List.copyOf(changed), List.copyOf(removed));
        List<LastChange> history = new ArrayList<>(readChangeHistory(repositoryRoot));
        history.add(lastChange);
        Path manifest = writeManifest(repositoryRoot, manifestVersion, current, lastChange, history);
        String scopeBase = chainScopeBase(repositoryRoot, head);
        List<String> blessed = pendingChangeSet(repositoryRoot, scopeBase);
        blessed.removeIf(SELF_FILES::contains);
        String chainHead = writeChainEntry(repositoryRoot, manifestVersion, manifest, lastChange, head, scopeBase,
                blessed);
        Path anchor = writeAnchor(repositoryRoot, manifest, manifestVersion, lastChange, chainHead);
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

    /** 三个门禁自身文件：重算必然改动它们，比对时要单独放行。 */
    static final List<String> SELF_FILES = List.of(MANIFEST_PATH, ANCHOR_PATH, CHAIN_PATH);

    /** 调 git 并取标准输出；非零退出返回空（调用方必须显式处理「没有」这个分支）。 */
    static Optional<String> gitOutput(Path repositoryRoot, String... arguments) {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(arguments));
        try {
            Process process = new ProcessBuilder(command)
                    .directory(repositoryRoot.toFile())
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            int exit = process.waitFor();
            return exit == 0 ? Optional.of(output) : Optional.empty();
        } catch (IOException error) {
            throw new IllegalStateException("无法执行 git（重算链必须锚定提交历史）: " + command, error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("执行 git 时被中断: " + command, error);
        }
    }

    /** 路径规范化的攻击面：`..`、绝对路径、盘符、反斜杠、`./` 段一律视为非法。 */
    static List<String> pathHygieneProblems(String path) {
        List<String> problems = new ArrayList<>();
        if (path.isBlank()) {
            problems.add("空白路径");
            return problems;
        }
        if (path.startsWith("/") || path.matches("^[A-Za-z]:.*")) {
            problems.add("绝对路径不得进入链条目: " + path);
        }
        if (path.indexOf('\\') >= 0) {
            problems.add("路径含反斜杠（必须用 / 分隔）: " + path);
        }
        for (String segment : path.split("/", -1)) {
            if ("..".equals(segment) || ".".equals(segment)) {
                problems.add("路径含 .. 或 . 段: " + path);
            }
            if (segment.isEmpty()) {
                problems.add("路径含空段（// 或结尾斜杠）: " + path);
            }
            if (segment.endsWith(" ") || segment.endsWith(".")) {
                problems.add("路径段以空格或点结尾（Windows 上会被折叠，与 git 记录的实际路径不再是一回事）: " + path);
            }
        }
        return problems;
    }

    /**
     * 重算链与 git 历史的绑定校验（第九轮 F1 重定，审查员第 C/D 轮穿透后）。
     *
     * <p>五件事，全部由 git 对象判定，不信任链条目自己写的任何「我锚在哪」：
     *
     * <ol>
     *   <li><b>区间真实</b>：{@code scopeBase} 与 {@code parentCommit} 都是提交对象，前者是后者的祖先；
     *   <li><b>上游绑定</b>：{@code scopeBase} 处的清单哈希必须等于上一条声明的清单哈希——首条也绑，
     *       要求它之前的那个提交里**没有清单**，否则首条可以从任意旧状态凭空起算；
     *   <li><b>末条绑 HEAD</b>：HEAD 处的清单哈希必须等于末条声明的清单哈希，未提交的重算与未重算的提交都会失败；
     *   <li><b>改动集合相等</b>：{@code git diff --no-renames --name-only scopeBase endpoint} 的端态集合
     *       （去掉三个门禁自身文件）必须与 {@code changed} **完全相等**。相等比子集硬：多声明一条也失败，
     *       于是「改末条 changed 塞路径」不再是零成本；端态比较天然含 merge 引入的改动，不需要逐提交审计；
     *   <li><b>路径卫生双向</b>：声明的路径与 git 实际吐出的路径都要过路径规范检查，且两侧都要确认不是符号链接。
     * </ol>
     */
    public static List<String> chainGitProblems(Path repositoryRoot) throws IOException {
        List<String> problems = new ArrayList<>();
        Path chainFile = repositoryRoot.resolve(CHAIN_PATH);
        if (!Files.isRegularFile(chainFile)) {
            problems.add("缺少重算链文件 " + CHAIN_PATH + "：链无法锚定到提交历史");
            return problems;
        }
        var entries = JsonSchemaLite.readJson(chainFile).path("entries");
        if (entries.isEmpty()) {
            problems.add("重算链为空");
            return problems;
        }
        String head = gitOutput(repositoryRoot, "rev-parse", "HEAD")
                .orElseThrow(() -> new IllegalStateException("仓库没有 HEAD 提交，重算链无法锚定"));
        int lastIndex = entries.size() - 1;
        for (int index = 0; index <= lastIndex; index++) {
            var entry = entries.get(index);
            String label = "链条目第 " + (index + 1) + " 条";
            String scopeBase = entry.path("scopeBase").asText("");
            String parentCommit = entry.path("parentCommit").asText("");
            if (!"commit".equals(commitType(repositoryRoot, scopeBase))) {
                problems.add(label + "的 scopeBase " + scopeBase + " 不是提交对象——声明的区间起点是伪造的");
                continue;
            }
            if (!"commit".equals(commitType(repositoryRoot, parentCommit))) {
                problems.add(label + "的 parentCommit " + parentCommit + " 不是提交对象——锚点凭空捏造");
                continue;
            }
            if (!isAncestor(repositoryRoot, scopeBase, parentCommit)) {
                problems.add(label + "的 scopeBase " + scopeBase + " 不在 parentCommit " + parentCommit
                        + " 的祖先链里——声明的区间是伪造的");
                continue;
            }
            if (index == lastIndex && !isAncestor(repositoryRoot, parentCommit, head)) {
                problems.add(label + "的 parentCommit " + parentCommit + " 不在 HEAD 的祖先链里——重算链没有锚在当前历史");
                continue;
            }
            problems.addAll(upstreamProblems(repositoryRoot, entries, index));
            if (index == lastIndex) {
                problems.addAll(headBindingProblems(repositoryRoot, head, entry, label));
            }
            String endpoint = index < lastIndex
                    ? entries.get(index + 1).path("scopeBase").asText("")
                    : head;
            if (!"commit".equals(commitType(repositoryRoot, endpoint))) {
                problems.add(label + "的区间终点 " + endpoint + " 不是提交对象——区间无法比对");
                continue;
            }
            problems.addAll(changedSetProblems(repositoryRoot, index, entry, scopeBase, endpoint, label));
        }
        return problems;
    }

    /** 上游绑定：scopeBase 处的清单必须正是上一条写下的那一份；首条要求该处没有清单。 */
    private static List<String> upstreamProblems(Path repositoryRoot, JsonNode entries, int index) {
        List<String> problems = new ArrayList<>();
        String label = "链条目第 " + (index + 1) + " 条";
        String scopeBase = entries.get(index).path("scopeBase").asText("");
        Optional<String> atBase = gitShowSha256(repositoryRoot, scopeBase, MANIFEST_PATH);
        if (index == 0) {
            if (atBase.isPresent()) {
                problems.add(label + "的 scopeBase 处已经存在清单（" + atBase.get()
                        + "）——首条必须从「没有清单」的起点开始，否则可以从任意旧状态凭空起算");
            }
            return problems;
        }
        String declared = entries.get(index - 1).path("manifestSha256").asText("");
        if (atBase.isEmpty()) {
            problems.add(label + "的 scopeBase 处没有清单，无法绑定上一条声明的 " + declared);
        } else if (!atBase.get().equals(declared)) {
            problems.add(label + "的 scopeBase 处登记清单的哈希是 " + atBase.get() + "，而上一条声明的是 " + declared
                    + "——链与 git 对象对不上（清单在区间起点之前就被改过）");
        }
        return problems;
    }

    /** 末条绑定 HEAD：未提交的重算、提交了却没重算，都会在这里失败。 */
    private static List<String> headBindingProblems(Path repositoryRoot, String head, JsonNode entry, String label) {
        List<String> problems = new ArrayList<>();
        Optional<String> manifestAtHead = gitShowSha256(repositoryRoot, head, MANIFEST_PATH);
        String declared = entry.path("manifestSha256").asText("");
        String atHead = manifestAtHead.orElse("HEAD 里没有 " + MANIFEST_PATH);
        if (!atHead.equals(declared)) {
            problems.add(label + "与 HEAD 解绑：HEAD 处的清单是 " + atHead + "，末条声明的是 " + declared
                    + "——重算了却没提交，或提交了却没重算");
        }
        if (gitShowSha256(repositoryRoot, head, ANCHOR_PATH).isEmpty()) {
            problems.add(label + "与 HEAD 解绑：HEAD 里没有 " + ANCHOR_PATH);
        }
        return problems;
    }

    /** 改动集合必须相等：端态 diff（去掉门禁自身文件）与 changed 逐条对齐，多声明与漏声明同样失败。 */
    private static List<String> changedSetProblems(
            Path repositoryRoot, int index, JsonNode entry, String scopeBase, String endpoint, String label) {
        List<String> problems = new ArrayList<>();
        List<String> declaredRaw = changedOf(entry);
        if (new TreeSet<>(declaredRaw).size() != declaredRaw.size()) {
            problems.add(label + "的 changed 有重复路径——声明集合必须与 git 端态 diff 一一对应");
        }
        List<String> actual = endpointDiff(repositoryRoot, scopeBase, endpoint);
        actual.removeIf(SELF_FILES::contains);
        for (String path : actual) {
            problems.addAll(pathHygieneProblems(path));
            if (isSymlinkAt(repositoryRoot, endpoint, path)) {
                problems.add(label + "的区间里出现符号链接（120000），不接受: " + path);
            }
        }
        for (String path : declaredRaw) {
            problems.addAll(pathHygieneProblems(path));
            if (isSymlinkAt(repositoryRoot, scopeBase, path) || isSymlinkAt(repositoryRoot, endpoint, path)) {
                problems.add(label + "声明的路径是符号链接（120000），不接受: " + path);
            }
        }
        Set<String> declared = new TreeSet<>(declaredRaw);
        Set<String> required = new TreeSet<>(actual);
        Set<String> undeclared = new TreeSet<>(required);
        undeclared.removeAll(declared);
        Set<String> extra = new TreeSet<>(declared);
        extra.removeAll(required);
        for (String path : undeclared) {
            problems.add(label + "之后改动过的文件没有被任何链条目声明: " + path);
        }
        for (String path : extra) {
            problems.add(label + "声明了区间里没有改动的文件: " + path);
        }
        return problems;
    }

    private static String commitType(Path repositoryRoot, String commit) {
        return gitOutput(repositoryRoot, "cat-file", "-t", commit).orElse("");
    }

    private static boolean isAncestor(Path repositoryRoot, String ancestor, String descendant) {
        return gitOutput(repositoryRoot, "merge-base", "--is-ancestor", ancestor, descendant).isPresent();
    }

    /**
     * 本次重算将要背书的改动集合：{@code scopeBase..HEAD} 的已提交改动，加上工作区里尚未提交的改动
     * （已跟踪的改动与未跟踪的新文件）。它必须等于「把当前工作区整体提交」后 git 会给出的端态 diff——
     * 重算在脏工作区上跑也不会漏声明，因为漏掉的那部分一定会出现在提交里。
     */
    static List<String> pendingChangeSet(Path repositoryRoot, String scopeBase) {
        Set<String> paths = new TreeSet<>(endpointDiff(repositoryRoot, scopeBase, "HEAD"));
        String tracked = gitOutput(repositoryRoot, "diff", "--no-renames", "--name-only", "-z", scopeBase)
                .orElseThrow(() -> new IllegalStateException(
                        "无法比对工作区与 " + scopeBase + "：重算链要声明本次重算背书的改动集合"));
        for (String path : tracked.split("\u0000")) {
            if (!path.isEmpty()) {
                paths.add(path);
            }
        }
        String untracked = gitOutput(repositoryRoot, "ls-files", "--others", "--exclude-standard", "-z")
                .orElseThrow(() -> new IllegalStateException("无法列出未跟踪文件：重算链要声明本次重算背书的改动集合"));
        for (String path : untracked.split("\u0000")) {
            if (!path.isEmpty()) {
                paths.add(path);
            }
        }
        return new ArrayList<>(paths);
    }

    /** 端态 diff：只看两个提交的树，天然包含 merge 引入的改动。 */
    static List<String> endpointDiff(Path repositoryRoot, String from, String to) {
        String raw = gitOutput(repositoryRoot, "diff", "--no-renames", "--name-only", "-z", from, to)
                .orElseThrow(() -> new IllegalStateException(
                        "无法比对端态 diff " + from + ".." + to + "：重算链的改动集合必须由 git 判定"));
        List<String> paths = new ArrayList<>();
        for (String path : raw.split("\u0000")) {
            if (!path.isEmpty()) {
                paths.add(path);
            }
        }
        return paths;
    }

    /** 符号链接判定：ls-tree 的模式位，取不到（路径在该提交里不存在）不算符号链接。 */
    private static boolean isSymlinkAt(Path repositoryRoot, String commit, String path) {
        return gitOutput(repositoryRoot, "ls-tree", commit, "--", path)
                .map(line -> line.startsWith("120000"))
                .orElse(false);
    }

    private static List<String> changedOf(JsonNode entry) {
        List<String> changed = new ArrayList<>();
        entry.path("changed").forEach(node -> changed.add(node.asText()));
        return List.copyOf(changed);
    }

    /** 锚点提交里某个文件的内容哈希（不存在返回空）。 */
    static Optional<String> gitShowSha256(Path repositoryRoot, String commit, String path) {
        List<String> command = new ArrayList<>(List.of("git", "show", commit + ":" + path));
        try {
            Process process = new ProcessBuilder(command)
                    .directory(repositoryRoot.toFile())
                    .redirectErrorStream(true)
                    .start();
            byte[] bytes = process.getInputStream().readAllBytes();
            int exit = process.waitFor();
            if (exit != 0) {
                return Optional.empty();
            }
            return Optional.of(sha256Hex(bytes));
        } catch (IOException error) {
            throw new IllegalStateException("无法执行 git show: " + command, error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("执行 git show 时被中断: " + command, error);
        }
    }

    /**
     * 删除必须被点名，而且点名要**可核对到具体那一条记录**（第九轮 F4 + 审查员穿透后收紧）：
     *
     * <ol>
     *   <li>声明文件必须与删除**同一次重算**产生（在本次 `added` 里，不是翻出一条旧声明）；
     *   <li>落点必须是 {@code records/roundN/removal-*.json}：根目录 {@code records/removal-*.json} 一律不认；
     *   <li>一条声明只能覆盖**一条**记录（`removed` 长度必须为 1，不许批量）；
     *   <li>声明理由（`reason`）必须点名被删记录的 {@code recordId} 与 {@code outcome}——从被删记录在
     *       上一个提交里的原文读出来，不接受自述。
     * </ol>
     */
    static void requireRemovalDeclarations(
            Path repositoryRoot,
            List<String> removed,
            List<String> added,
            Map<String, String> previousHashes)
            throws IOException {
        if (removed.isEmpty()) {
            return;
        }
        Path records = repositoryRoot.resolve("records");
        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(records)) {
            try (Stream<Path> walk = Files.walk(records)) {
                walk.filter(path -> path.getFileName().toString().startsWith("removal-"))
                        .filter(path -> path.toString().endsWith(".json"))
                        .sorted()
                        .forEach(files::add);
            }
        }
        List<String> problems = new ArrayList<>();
        for (String path : removed) {
            String registered = previousHashes.getOrDefault(path, "");
            List<String> covering = new ArrayList<>();
            for (Path file : files) {
                JsonNode body = JsonSchemaLite.readJson(file);
                for (JsonNode entry : body.path("removed")) {
                    if (entry.path("path").asText("").equals(path)) {
                        covering.add(repositoryRoot.relativize(file).toString().replace('\\', '/'));
                    }
                }
            }
            if (covering.isEmpty()) {
                problems.add(path + "（没有被任何 records/roundN/removal-*.json 点名）");
                continue;
            }
            for (String declaration : covering) {
                problems.addAll(removalDeclarationProblems(repositoryRoot, path, registered, added, declaration));
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(
                    "删除冻结文件必须先有删除声明（records/roundN/removal-*.json，逐条写明路径与清单登记的原始哈希）: "
                            + problems);
        }
    }

    private static List<String> removalDeclarationProblems(
            Path repositoryRoot, String removedPath, String registeredHash, List<String> added, String declaration)
            throws IOException {
        List<String> problems = new ArrayList<>();
        if (!added.contains(declaration)) {
            problems.add(declaration + "（声明不是本次重算新增的：删除与声明必须在同一次提交里）");
        }
        if (!declaration.matches("^records/round[0-9]+/removal-[^/]+\\.json$")) {
            problems.add(declaration + "（落点必须是 records/roundN/removal-*.json，records/ 根目录不认）");
        }
        JsonNode body = JsonSchemaLite.readJson(repositoryRoot.resolve(declaration));
        var entries = body.path("removed");
        if (entries.size() != 1) {
            problems.add(declaration + "（一条声明只能覆盖一条记录，实际声明了 " + entries.size() + " 条）");
        }
        String declaredSha = entries.size() == 1 ? entries.get(0).path("sha256").asText("") : "";
        if (!declaredSha.equals(registeredHash)) {
            problems.add(declaration + "（删除声明里的哈希 " + declaredSha + " 与清单登记的 " + registeredHash + " 不一致）");
        }
        String entryReason = entries.size() == 1
                ? entries.get(0).path("reason").asText("")
                : "";
        String declarationReason = body.path("reason").asText("") + " " + entryReason;
        if (!reasonNamesDeletedRecord(repositoryRoot, removedPath, declarationReason)) {
            problems.add(declaration + "（删除理由既没有点名被删记录的 recordId/outcome，也没有写出被删路径，"
                    + "无法核对删的是哪一条）");
        }
        return problems;
    }

    /**
     * 删除理由是否点名了被删的那一条：优先要 recordId 与 outcome，两者都读不出来（被删的不是记录文件，
     * 例如测试或 schema）时退到「理由里写出被删路径」——可核对的东西必须存在，不接受空口理由。
     */
    private static boolean reasonNamesDeletedRecord(Path repositoryRoot, String removedPath, String reason) {
        JsonNode deleted = gitShowJson(repositoryRoot, "HEAD", removedPath);
        List<String> identifiers = new ArrayList<>();
        for (String field : List.of("recordId", "outcome")) {
            String value = deleted.path(field).asText("");
            if (!value.isEmpty()) {
                identifiers.add(value);
            }
        }
        if (identifiers.isEmpty()) {
            return reason.contains(removedPath);
        }
        return identifiers.stream().allMatch(reason::contains);
    }

    /** 某个提交里某个文件的 JSON 原文；读不到或不是 JSON（测试、schema 等）就是空对象。 */
    static JsonNode gitShowJson(Path repositoryRoot, String commit, String path) {
        ObjectMapper mapper = new ObjectMapper();
        String text = gitOutput(repositoryRoot, "show", commit + ":" + path).orElse("");
        try {
            return mapper.readTree(text.isBlank() || !text.stripLeading().startsWith("{") ? "{}" : text);
        } catch (IOException failure) {
            throw new IllegalStateException("无法解析 " + commit + ":" + path + " 的原文: " + failure.getMessage(), failure);
        }
    }

    /**
     * 路径级历史规则：某路径只要在 git 历史里以 {@code records/**} 出现过、被移除过，之后以同一路径重新加入时，
     * 内容哈希必须与**首次移除前**一致。这杀死「先删掉 FAIL 记录、再用翻转后的版本加回来」这条零勘误路径，
     * 也顺带覆盖「改名后再加回」——改名的路径同样是「不同路径」，不会被当成同一条记录。
     */
    public static List<String> recordsPathHistoryProblems(Path repositoryRoot) {
        List<String> problems = new ArrayList<>();
        String commits = gitOutput(repositoryRoot, "rev-list", "--reverse", "HEAD", "--", "records").orElse("");
        Map<String, String> lastHashBeforeRemoval = new LinkedHashMap<>();
        Set<String> seen = new TreeSet<>();
        for (String commit : commits.lines().toList()) {
            if (commit.isBlank()) {
                continue;
            }
            String names = gitOutput(repositoryRoot, "diff-tree", "--no-commit-id", "--no-renames",
                    "--name-status", "-r", commit.trim()).orElse("");
            for (String line : names.lines().toList()) {
                String[] parts = line.split("\t");
                if (parts.length < 2 || !parts[1].startsWith("records/")) {
                    continue;
                }
                String status = parts[0];
                String path = parts[1];
                if (status.startsWith("D")) {
                    gitShowSha256(repositoryRoot, commit.trim() + "^", path)
                            .ifPresent(hash -> lastHashBeforeRemoval.put(path, hash));
                    continue;
                }
                if (status.startsWith("A") || status.startsWith("M")) {
                    String current = gitShowSha256(repositoryRoot, commit.trim(), path).orElse("");
                    String first = lastHashBeforeRemoval.get(path);
                    if (first != null && !first.equals(current)) {
                        problems.add(path + "（记录路径被移除后又以不同内容加回：移除前 " + first + "，现在 "
                                + current + "——记录不可改写，更正必须新增记录）");
                    }
                    if (seen.add(path) && first == null) {
                        lastHashBeforeRemoval.remove(path);
                    }
                }
            }
        }
        return problems;
    }

    /**
     * 空目录规则：某轮的记录目录变空，只有在该目录里最后一条记录被删除声明覆盖时才合法；
     * 而历史里存在过、现在整轮目录消失的，必须报错（整轮消失不是「删一条」）。
     */
    public static List<String> emptyRoundDirectoryProblems(Path repositoryRoot) throws IOException {
        List<String> problems = new ArrayList<>();
        Path records = repositoryRoot.resolve("records");
        if (!Files.isDirectory(records)) {
            problems.add("records/ 目录不存在：记录系统是整个契约的证据载体");
            return problems;
        }
        Set<String> declaredRemovals = new TreeSet<>();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(records)) {
            walk.filter(path -> path.getFileName().toString().startsWith("removal-"))
                    .filter(path -> path.toString().endsWith(".json"))
                    .sorted()
                    .forEach(files::add);
        } catch (IOException failure) {
            throw new IllegalStateException("无法遍历 records/ 下的删除声明: " + failure.getMessage(), failure);
        }
        for (Path file : files) {
            for (JsonNode entry : JsonSchemaLite.readJson(file).path("removed")) {
                declaredRemovals.add(entry.path("path").asText(""));
            }
        }
        String history = gitOutput(repositoryRoot, "rev-list", "--reverse", "HEAD", "--", "records").orElse("");
        Set<String> roundsInHistory = new TreeSet<>();
        for (String commit : history.lines().toList()) {
            String names = gitOutput(repositoryRoot, "diff-tree", "--no-commit-id", "--no-renames",
                    "--name-only", "-r", commit.trim()).orElse("");
            for (String path : names.lines().toList()) {
                if (path.startsWith("records/round")) {
                    String round = path.substring(0, path.indexOf('/', "records/".length()));
                    roundsInHistory.add(round);
                }
            }
        }
        for (String round : roundsInHistory) {
            Path directory = repositoryRoot.resolve(round);
            if (!Files.isDirectory(directory)) {
                problems.add(round + " 整轮目录在历史里存在过、现在消失了——删除记录必须逐条走删除声明");
                continue;
            }
            List<Path> recordsHere;
            try (Stream<Path> stream = Files.list(directory)) {
                recordsHere = stream.filter(path -> path.toString().endsWith(".json")).toList();
            } catch (IOException failure) {
                throw new IllegalStateException("无法列出 " + round + ": " + failure.getMessage(), failure);
            }
            if (recordsHere.isEmpty()
                    && declaredRemovals.stream().noneMatch(path -> path.startsWith(round + "/"))) {
                problems.add(round + " 变成空目录，且没有任何删除声明覆盖该目录下的记录——空目录不是「删掉一条记录」的合法形态");
            }
        }
        return problems;
    }

    /**
     * records/** 只增不改，**零例外**：任何既有记录的哈希变化都拒绝重算。
     *
     * <p>为什么不给「勘误」留白名单：曾经的白名单从 records/ 下任意记录收集 AMEND_RECORD 指令、并用子串匹配自由文本，
     * 于是一句中文就能给任意历史记录开豁免——把已经冻结的监测结论从 FAIL 改成 PASS 也能过门禁（第六轮人工复核实测）。
     * 豁免通路本身就是漏洞，所以整条路封掉。
     *
     * <p>勘误只能以**新记录**存在：{@code recordType: "AMENDMENT"}，带 {@code targetFileSha256}（必须是清单里登记的原始哈希）、
     * {@code targetPath}（必须能在原文里解析）、{@code originalValueSha256}（必须等于原值），由
     * {@link dev.unimute.decision.AmendmentChecks} 校验、{@link dev.unimute.decision.EffectiveRecords} 负责读取侧叠加。
     */
    static void requireNoRecordRewrites(List<String> changedPaths) {
        List<String> offenders = new ArrayList<>();
        for (String path : changedPaths) {
            if (path.startsWith("records/")) {
                offenders.add(path);
            }
        }
        if (!offenders.isEmpty()) {
            throw new IllegalArgumentException("records/** 只增不改（零例外）：这些既有记录被就地改写: " + offenders
                    + "；勘误请新增 recordType=AMENDMENT 的记录，而不是改写历史文件");
        }
    }

    /**
     * 写出重算链并返回末条指纹（供锚文件绑定）。
     *
     * <p>**链是 git 历史的投影，不是权威**：内容完全由「所有改动过清单的提交」重建——每个这样的提交一条，
     * 取 {@code scopeBase = 上一个改动清单的提交}（首条取仓库根提交）、{@code parentCommit = 该提交的父提交}、
     * {@code manifestSha256 = 该提交里的清单哈希}、{@code changed = diff(scopeBase, 该提交) 去掉三个门禁自身文件}。
     * 本次尚未提交的重算作为待提交条目追加在末尾（{@code parentCommit = HEAD}）。
     *
     * <p>校验因此不需要相信这个文件：{@link #chainGitProblems} 拿文件与重建结果逐条逐字段比对。
     * 伪造链只能靠伪造提交历史，而那要 force-push，在历史里可见。
     */
    private static String writeChainEntry(
            Path repositoryRoot,
            String version,
            Path manifest,
            LastChange lastChange,
            String parentCommit,
            String scopeBase,
            List<String> changed)
            throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        List<ObjectNode> entries = new ArrayList<>(rebuildEntries(repositoryRoot, parentCommit));
        ObjectNode pending = mapper.createObjectNode();
        pending.put("seq", entries.size() + 1);
        pending.put("version", version);
        pending.put("scopeBase", scopeBase);
        pending.put("parentCommit", parentCommit);
        pending.put("manifestSha256", sha256Hex(Files.readAllBytes(manifest)));
        ArrayNode changedNode = pending.putArray("changed");
        new TreeSet<>(changed).forEach(changedNode::add);
        pending.put("reason", lastChange.reason());
        entries.add(pending);

        ObjectNode root = mapper.createObjectNode();
        root.put("chainNote",
                "链是 git 历史的投影：每条对应一个改动过清单的提交（末条是尚未提交的本次重算）。"
                        + "校验时由 git 历史重建期望值逐字段比对，改这个文件只会让它与历史不符。");
        ArrayNode array = root.putArray("entries");
        String previousEntry = "";
        for (ObjectNode entry : entries) {
            entry.put("previousEntrySha256", previousEntry);
            previousEntry = sha256Hex(entryFingerprint(entry));
            array.add(entry);
        }
        Files.writeString(repositoryRoot.resolve(CHAIN_PATH), toJsonLf(mapper, root) + "\n");
        return previousEntry;
    }

    /**
     * 由 git 历史重建截止 {@code head} 的全部链条目：每个改动过清单的提交一条，字段全部来自 git 对象。
     */
    static List<ObjectNode> rebuildEntries(Path repositoryRoot, String head) {
        List<ObjectNode> entries = new ArrayList<>();
        ObjectMapper mapper = new ObjectMapper();
        String manifestCommits = gitOutput(repositoryRoot, "rev-list", "--reverse", head, "--", MANIFEST_PATH)
                .orElseThrow(() -> new IllegalStateException(
                        "无法列出改动过清单的提交：链是 git 历史的投影，缺了它无法重建"));
        String previous = rootCommit(repositoryRoot, head);
        for (String commit : manifestCommits.lines().toList()) {
            if (commit.isBlank()) {
                continue;
            }
            String trimmed = commit.trim();
            ObjectNode entry = mapper.createObjectNode();
            entry.put("seq", entries.size() + 1);
            entry.put("version", versionAt(repositoryRoot, trimmed));
            entry.put("scopeBase", previous);
            entry.put("parentCommit", gitOutput(repositoryRoot, "rev-parse", trimmed + "^").orElse(previous));
            entry.put("manifestSha256", gitShowSha256(repositoryRoot, trimmed, MANIFEST_PATH).orElse(""));
            ArrayNode changedNode = entry.putArray("changed");
            List<String> changed = endpointDiff(repositoryRoot, previous, trimmed);
            changed.removeIf(SELF_FILES::contains);
            new TreeSet<>(changed).forEach(changedNode::add);
            entry.put("reason", "");
            entries.add(entry);
            previous = trimmed;
        }
        return entries;
    }

    /** 某个提交里清单登记的版本号（重建历史条目时用）；取不到就是空串。 */
    private static String versionAt(Path repositoryRoot, String commit) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper()
                    .readTree(gitOutput(repositoryRoot, "show", commit + ":" + MANIFEST_PATH).orElse(""))
                    .path("frozenVersion").asText("");
        } catch (IOException failure) {
            throw new IllegalStateException("无法解析提交 " + commit + " 里的清单: " + failure.getMessage(), failure);
        }
    }

    /** 链条目的指纹：只取绑定字段，理由文本变化不影响串联。 */
    static byte[] entryFingerprint(JsonNode entry) {
        StringBuilder changed = new StringBuilder();
        entry.path("changed").forEach(node -> changed.append(node.asText()).append(','));
        String text = entry.path("seq").asInt(0)
                + "|" + entry.path("version").asText("")
                + "|" + entry.path("scopeBase").asText("")
                + "|" + entry.path("parentCommit").asText("")
                + "|" + entry.path("manifestSha256").asText("")
                + "|" + entry.path("previousEntrySha256").asText("")
                + "|" + changed;
        return text.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 本条目背书区间的起点：上一次重算写下的那个提交。
     *
     * <p>历史里还没有任何提交改过清单时（新仓库的首次重算）取仓库根提交：首条也必须有一个可核对的起点。
     */
    static String chainScopeBase(Path repositoryRoot, String head) {
        return gitOutput(repositoryRoot, "rev-list", "-n", "1", head, "--", MANIFEST_PATH)
                .filter(text -> !text.isBlank())
                .orElseGet(() -> rootCommit(repositoryRoot, head));
    }

    private static String rootCommit(Path repositoryRoot, String head) {
        return gitOutput(repositoryRoot, "rev-list", "--max-parents=0", head)
                .filter(text -> !text.isBlank() && !text.contains("\n"))
                .orElseThrow(() -> new IllegalArgumentException(
                        "找不到仓库根提交：重算链的首条必须有一个可核对的起点"));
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
        for (int index = 0; index < entries.size(); index++) {
            var entry = entries.get(index);
            if (entry.path("seq").asInt(0) != index + 1) {
                problems.add("链条目序号必须从 1 连续递增：第 " + (index + 1) + " 条写的是 "
                        + entry.path("seq").asInt(0));
            }
            for (String field : List.of("scopeBase", "parentCommit", "manifestSha256")) {
                if (entry.path(field).asText("").isBlank()) {
                    problems.add("链条目第 " + (index + 1) + " 条缺少 " + field + "：该条无法被核对");
                }
            }
            if (index > 0) {
                String expected = sha256Hex(entryFingerprint(entries.get(index - 1)));
                String actual = entry.path("previousEntrySha256").asText("");
                if (!expected.equals(actual)) {
                    problems.add("重算链断裂：第 " + (index + 1) + " 条的 previousEntrySha256 与前一条的指纹不一致"
                            + "（旧 " + expected + "，实际 " + actual + "）——清单或锚文件被手工改动过");
                }
            } else if (!entry.path("previousEntrySha256").asText("").isEmpty()) {
                problems.add("重算链首条的 previousEntrySha256 必须为空：它没有上游可串联");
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
        if (!last.path("manifestSha256").asText("").equals(manifestHash)) {
            problems.add("重算链断裂：最后一链记录的清单哈希（" + last.path("manifestSha256").asText("")
                    + "）与当前清单（" + manifestHash + "）不一致——清单被手工改动过，没有重新走 freezeContract");
        }
        var anchorNode = JsonSchemaLite.readJson(anchor);
        if (!anchorNode.path("sha256").asText("").equals(manifestHash)) {
            problems.add("锚文件登记的清单哈希与当前清单不一致——锚文件或清单被手工改动过，没有重新走 freezeContract");
        }
        String lastFingerprint = sha256Hex(entryFingerprint(last));
        if (!anchorNode.path("chainHeadSha256").asText("").equals(lastFingerprint)) {
            problems.add("锚文件没有锚住最后一链条目（锚文件记 " + anchorNode.path("chainHeadSha256").asText("")
                    + "，末条指纹 " + lastFingerprint + "）——末条被改过，或重算没有同时写两条");
        }
        return problems;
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
            Path repositoryRoot, Path manifest, String version, LastChange lastChange, String chainHead)
            throws IOException {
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
        root.put("chainHeadSha256", chainHead);
        root.put("chainHeadNote",
                "链条目的只追加哈希锚：本字段是最后一次重算写下的末条指纹。改末条 changed 必须同时改本字段，"
                        + "而末条的 changed 由 git 端态 diff 判定，改不动——两根绳索任断一根都会在 ContractIntegrityTest 里报出来。");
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
