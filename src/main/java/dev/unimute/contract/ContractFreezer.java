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
            // 整目录而不是逐个文件：覆盖测试（ContractIntegrityTest#manifestCoversEveryProtectedFile）
            // 的根就是 contracts 全目录，两处口径不一致时新增的契约文件可以绕过冻结门禁。
            // 三个账本文件在 hashTree 里显式排除（自指：清单不能把自己算进自己）。
            "contracts",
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
        requireNoRecordRewrites(repositoryRoot, changedRaw);
        requireRemovalDeclarations(repositoryRoot, removed, previous);
        String head;
        try {
            head = gitOutput(repositoryRoot, "rev-parse", "HEAD");
        } catch (IllegalStateException notARepository) {
            throw new IllegalArgumentException(
                    "重算必须在 git 仓库里运行：重算链要锚定到提交历史，否则链可以凭空伪造", notARepository);
        }

        String manifestVersion = nextVersion(readManifestVersion(repositoryRoot));
        LastChange lastChange = new LastChange(reason.trim(), List.copyOf(added), List.copyOf(changed), List.copyOf(removed));
        List<LastChange> history = new ArrayList<>(readChangeHistory(repositoryRoot));
        history.add(lastChange);
        Path manifest = writeManifest(repositoryRoot, manifestVersion, current, lastChange, history);
        Path anchor = writeAnchor(repositoryRoot, manifest, manifestVersion, lastChange);
        writeChainEntry(repositoryRoot, manifestVersion, manifest, anchor, lastChange, head,
                gitHeadParent(repositoryRoot),
                List.copyOf(added),
                declaredPaths(repositoryRoot, head, current, changedRaw),
                List.copyOf(removed));
        return new Outcome(manifest, anchor, List.copyOf(added), List.copyOf(changed), List.copyOf(removed));
    }

    /**
     * 这一条链条目要声明的路径 = 清单差异 ∪ <b>链校验现在正在报的那批未认领路径</b>。
     *
     * <p>只按清单哈希求差是不够的：把一份冻结文件改坏了又改回去（内容与冻结字节相同），净差异为零，
     * 于是链上看不见任何条目为它负责。而链校验问的是「这一段历史里谁声明了你」，**认领必须来自该段之后
     * 的条目**——早于它的那条声明（比如它本来就在清单里时的某次改动）救不了它。结果是一条本来干净的链
     * 报「第 84 条之后改动过的文件没有被任何链条目声明」，而第 84 条是很久以前的一条。
     *
     * <p>所以认领范围取「链校验当前算出来的那批未认领路径」：这正是它要求的东西，不多也不少。
     * 早于缺口、晚于缺口的猜测都不做——多认领会把「这条链逐提交可核」变成一句空话。
     */
    private static List<String> declaredPaths(
            Path repositoryRoot, String head, Map<String, String> current, List<String> fromDiff)
            throws IOException {
        List<String> declared = new ArrayList<>(fromDiff);
        for (String touched : undeclaredTouchedPaths(repositoryRoot, head, chainEntries(repositoryRoot))) {
            boolean already = declared.stream().anyMatch(path -> path.equalsIgnoreCase(touched));
            if (!already) {
                declared.add(touched);
            }
        }
        return List.copyOf(declared);
    }

    /**
     * 链校验的谓词本体（与 {@link #chainProblems} 同一套判据）：返回「某一段里被改动过、而该段及之后的
     * 条目里没人声明」的冻结路径。抽出来是为了让重算只认领它真正要的那些路径，而不是把所有历史路径
     * 一股脑塞进最新一条。
     */
    private static Set<String> undeclaredTouchedPaths(Path repositoryRoot, String head, List<JsonNode> entries)
            throws IOException {
        // 与读端（chainGitProblems）同一套边界：`historyRewrite.atEntrySeq` 之前的分段，其 `from` 侧的提交
        // 在重写之后已经解析不到（`rev-list` 退出码 128）。读端对边界之前的条目是 continue 的，写端若不
        // 照做，就会在重算时打到一个永远算不出来的分段上——那是「按声明的时间点分段」这条规则漏了一半。
        int rewriteBoundary = chainRootOf(repositoryRoot).path("historyRewrite").path("atEntrySeq").asInt(0);
        Set<String> offenders = new TreeSet<>();
        for (int index = 0; index < entries.size(); index++) {
            String commit = entries.get(index).path("commit").asText("");
            if (commit.isBlank()) {
                continue;
            }
            if (rewriteBoundary > 0 && entries.get(index).path("seq").asInt(0) < rewriteBoundary) {
                continue;
            }
            String next = index + 1 < entries.size() ? entries.get(index + 1).path("commit").asText("") : head;
            Set<String> allowedLower = new TreeSet<>();
            for (int later = index; later < entries.size(); later++) {
                for (String path : declaredOf(entries.get(later))) {
                    allowedLower.add(path.toLowerCase(java.util.Locale.ROOT));
                }
            }
            if (!next.isBlank() && !gitCommitResolvable(repositoryRoot, next)) {
                // 下一条条目的 commit 解析不到（伪造/历史被改写）：它自己会被判「不在祖先链」，
                // 这里不再拿它求这一段的改动集合——用解析不到的提交去 rev-list 只会得到「命令没跑成」。
                continue;
            }
            for (String touched : filesTouchedBetween(repositoryRoot, commit, next)) {
                if (coveredByRoots(touched) && !allowedLower.contains(touched.toLowerCase(java.util.Locale.ROOT))) {
                    offenders.add(touched);
                }
            }
        }
        return offenders;
    }

    /** 链文件本体（不存在时返回空对象）。 */
    private static JsonNode chainRootOf(Path repositoryRoot) throws IOException {
        Path chainFile = repositoryRoot.resolve(CHAIN_PATH);
        return Files.isRegularFile(chainFile)
                ? JsonSchemaLite.readJson(chainFile)
                : new ObjectMapper().createObjectNode();
    }

    private static List<JsonNode> chainEntries(Path repositoryRoot) throws IOException {
        Path chainFile = repositoryRoot.resolve(CHAIN_PATH);
        if (!Files.isRegularFile(chainFile)) {
            return List.of();
        }
        List<JsonNode> entries = new ArrayList<>();
        for (JsonNode entry : JsonSchemaLite.readJson(chainFile).path("entries")) {
            entries.add(entry);
        }
        return List.copyOf(entries);
    }

    /** 实测数的构成：把路径列出来，读的人才能自己核对「这个 4 是哪来的」。 */
    private static String describeComposition(List<String> paths) {
        if (paths.isEmpty()) {
            return "0";
        }
        List<String> names = new ArrayList<>();
        for (String path : paths) {
            names.add(path.substring(path.lastIndexOf('/') + 1));
        }
        return paths.size() + "（" + String.join("、", names) + "）";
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
                        + value + "，实测 " + actual[index] + "。实测数是这样算的——新增 "
                        + describeComposition(added) + "；变更 " + describeComposition(changed) + "；移除 "
                        + describeComposition(removed) + "。注意 diff 里含 records/** 与 contracts/** 自身的改动"
                        + "（例如新写的 records/roundN/removal-*.json 本身就算一个新增文件）");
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

    /**
     * 一次 git 调用的<b>退出码与输出</b>。这个 record 存在的唯一理由是：{@link #gitOutput} 早先把非零退出
     * 读成空字符串，于是「命令失败了」与「命令成功但没有输出」长得一模一样。
     *
     * <p>真实事故：`freeze` job 的 checkout 没有 `fetch-depth: 0`，浅克隆里 `git rev-list <条目提交>..HEAD`
     * 直接报 `fatal: Invalid revision range`（退出码 128），而写端把它读成「这一段没有任何文件被改动」，
     * 于是删除的类与新增的 `.tsv` 夹具永远不会被任何链条目认领；读端跑在全历史的 job 里，照样报红。
     * 三条重算链用例就这么红了整整几轮，而每一轮的产物看上去都正常（`parentCommit` 六条全空是唯一的痕迹）。
     *
     * <p>所以：**失败不许长得像「空」**。退出码非零时要么抛，要么由调用方显式判态（`merge-base
     * --is-ancestor` 的 1 是「不是祖先」这个真答案，不是错误）。
     */
    private record GitRun(int status, String output) {
    }

    private static GitRun gitRun(Path repositoryRoot, String... arguments) {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(arguments));
        try {
            Process process = new ProcessBuilder(command)
                    .directory(repositoryRoot.toFile())
                    .redirectErrorStream(true)
                    .start();
            String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            int status = process.waitFor();
            return new GitRun(status, output);
        } catch (IOException error) {
            throw new IllegalStateException("无法执行 git（重算链必须锚定提交历史）: " + command, error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("执行 git 时被中断: " + command, error);
        }
    }

    /** git 的输出；<b>非零退出直接抛</b>，绝不再把失败折成空串。 */
    static String gitOutput(Path repositoryRoot, String... arguments) {
        GitRun run = gitRun(repositoryRoot, arguments);
        if (run.status() != 0) {
            throw new IllegalStateException("git 退出码 " + run.status() + "（" + String.join(" ", arguments)
                    + "）——这不是「没有改动」，是命令没跑成。若是浅克隆，freeze job 需要 fetch-depth: 0。输出："
                    + run.output());
        }
        return run.output();
    }

    /**
     * 允许「非零退出本身就是一个答案」的两处之一：`merge-base --is-ancestor` 的 1 = 不是祖先。
     * 其余非零（128 之类）是命令没跑成，照样抛——浅克隆里它会以 128 出现，那正是必须暴露的形态。
     */
    static boolean gitIsAncestor(Path repositoryRoot, String ancestor, String descendant) {
        if (!gitCommitResolvable(repositoryRoot, ancestor)) {
            // 伪造的链条目正长这样：commit 字段指向一个根本不存在的对象。**对象不存在就是「不是祖先」
            // 这个答案本身**，既不能借「命令没跑成」把它升级成异常（那会让伪造检测变成崩溃），
            // 也不能当祖先放过。两种错法都会把专门抓篡改的这条链变成可伪造的链。
            return false;
        }
        GitRun run = gitRun(repositoryRoot, "merge-base", "--is-ancestor", ancestor, descendant);
        if (run.status() == 0) {
            return true;
        }
        if (run.status() == 1) {
            return false;
        }
        throw new IllegalStateException("git merge-base --is-ancestor 退出码 " + run.status() + "（"
                + ancestor + " → " + descendant + "）——不是「不在祖先链」，是命令没跑成。输出：" + run.output());
    }

    /**
     * 这个 revision 能不能解析成一个提交对象。只回答「有没有」，不回答「是不是祖先」——
     * 两件事分开，是因为「对象不存在」是我们必须当作答案处理的一种正常输入（伪造的链条目），
     * 而「git 跑不起来」必须抛。混在一起时，前一版把伪造样例变成了崩溃，后一版把崩溃变成了静默放过。
     */
    static boolean gitCommitResolvable(Path repositoryRoot, String revision) {
        return gitRun(repositoryRoot, "rev-parse", "--verify", "--quiet", revision + "^{commit}").status() == 0;
    }

    /**
     * 锚点条目的 {@code parentCommit}。空串<b>只允许</b>出现在「HEAD 是根提交」这一种情形：
     * 早先这里写的是 `git rev-parse HEAD^` 的 `orElse("")`，于是在浅克隆里失败被吞掉，链条目的
     * {@code parentCommit} 静默写空（seq 196–201 六条全空），而读的人只会以为那是个可选字段。
     */
    static String gitHeadParent(Path repositoryRoot) {
        GitRun parent = gitRun(repositoryRoot, "rev-parse", "HEAD^");
        if (parent.status() == 0) {
            return parent.output();
        }
        int commits = Integer.parseInt(gitOutput(repositoryRoot, "rev-list", "--count", "HEAD").lines()
                .findFirst().orElse("0").trim());
        if (commits <= 1) {
            return "";
        }
        throw new IllegalStateException("取不到 HEAD^ 而仓库里有 " + commits + " 个提交——这是浅克隆或历史缺失，"
                + "不是根提交。freeze job 的 checkout 需要 fetch-depth: 0。输出：" + parent.output());
    }

    /**
     * 某个提交里是否存在该路径。`ls-tree` 对不存在的路径<b>退出码仍是 0、只输出空</b>，
     * 所以「空输出」在这里是「确实没有」的真答案；非零退出才是命令没跑成，照样抛。
     */
    static Optional<String> gitListedPath(Path repositoryRoot, String commit, String path) {
        String listing = gitOutput(repositoryRoot, "ls-tree", commit, "--", path);
        return listing.isBlank() ? Optional.empty() : Optional.of(listing);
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
        for (String segment : path.split("/")) {
            if ("..".equals(segment) || ".".equals(segment)) {
                problems.add("路径含 .. 或 . 段: " + path);
            }
        }
        return problems;
    }

    /**
     * 重算链与 git 历史的绑定校验（第九轮 F1）。三件事按顺序验：
     *
     * <ol>
     *   <li><b>祖先关系</b>：每个链条目的 commit 必须真的在 HEAD 的祖先链里；
     *   <li><b>哈希绑定</b>：{@code git show <commit>:contracts/frozen-files.json} 的 sha256 必须等于**上一条**
     *       链条目记录的 manifestSha256——链说它锚在哪个状态，由 git 对象本身判定；
     *   <li><b>改动集合</b>：从该锚点往后的每个提交改过的文件，必须 ⊆ 后续链条目声明过的 changed ∪ 三个门禁自身文件。
     *       用 {@code --no-renames} 与逐提交列表，先删后加（净变化为零）也按「出现过」处理。
     * </ol>
     */
    public static List<String> chainGitProblems(Path repositoryRoot) throws IOException {
        List<String> problems = new ArrayList<>();
        Path chainFile = repositoryRoot.resolve(CHAIN_PATH);
        if (!Files.isRegularFile(chainFile)) {
            problems.add("缺少重算链文件 " + CHAIN_PATH + "：链无法锚定到提交历史");
            return problems;
        }
        var chainRoot = JsonSchemaLite.readJson(chainFile);
        var entries = chainRoot.path("entries");
        if (entries.isEmpty()) {
            problems.add("重算链为空");
            return problems;
        }
        // 历史改写边界：早期分支重写之后，边界之前的锚点已经解析不到真实提交。
        // 这里既不删条目也不重算它们的哈希——那是把证据改写成我自己的说法；
        // 边界本身写在链尾（有 commit、锚在真实历史里），谁来看都能看出「这里被显式声明过一次改写」。
        int rewriteBoundary = chainRoot.path("historyRewrite").path("atEntrySeq").asInt(0);
        if (rewriteBoundary < 0) {
            problems.add("historyRewrite.atEntrySeq 不得为负: " + rewriteBoundary);
            rewriteBoundary = 0;
        }
        String head;
        try {
            head = gitOutput(repositoryRoot, "rev-parse", "HEAD");
        } catch (IllegalStateException noHead) {
            throw new IllegalStateException("仓库没有 HEAD 提交，重算链无法锚定", noHead);
        }

        for (int index = 0; index < entries.size(); index++) {
            var entry = entries.get(index);
            String commit = entry.path("commit").asText("");
            if (commit.isEmpty()) {
                problems.add("链条目第 " + (index + 1) + " 条没有 commit：无法锚定到提交历史");
                continue;
            }
            if (entry.path("seq").asInt(0) != index + 1) {
                problems.add("链条目序号必须从 1 连续递增：第 " + (index + 1) + " 条写的是 "
                        + entry.path("seq").asInt(0));
            }
            if (rewriteBoundary > 0 && entry.path("seq").asInt(0) < rewriteBoundary) {
                // 边界之前：序号与非空 commit 上面已经验过，锚点校验按声明豁免（原因写在 historyRewrite.reason）。
                continue;
            }
            if (!gitIsAncestor(repositoryRoot, commit, head)) {
                problems.add("链条目第 " + (index + 1) + " 条的 commit " + commit
                        + " 不在 HEAD 的祖先链里——锚点凭空捏造或历史被改写");
                continue;
            }
            for (String path : declaredOf(entry)) {
                problems.addAll(pathHygieneProblems(path));
                if (isSymlink(repositoryRoot, commit, path)) {
                    problems.add("链条目声明的路径是符号链接（120000），不接受: " + path);
                }
            }
            if (index > 0) {
                String previousManifestSha = entries.get(index - 1).path("manifestSha256").asText("");
                Optional<String> atCommit = gitShowSha256(repositoryRoot, commit, MANIFEST_PATH);
                if (atCommit.isEmpty()) {
                    problems.add("链条目第 " + (index + 1) + " 条的锚点提交里没有 " + MANIFEST_PATH);
                } else if (!atCommit.get().equals(previousManifestSha)) {
                    problems.add("链条目第 " + (index + 1) + " 条的锚点提交里登记清单的哈希是 " + atCommit.get()
                            + "，而上一条链条目声明的是 " + previousManifestSha
                            + "——链与 git 对象对不上（清单在锚点之前就被改过）");
                }
            }
            String nextCommit = index + 1 < entries.size()
                    ? entries.get(index + 1).path("commit").asText("")
                    : head;
            Set<String> allowed = new TreeSet<>(SELF_FILES);
            for (int later = index; later < entries.size(); later++) {
                allowed.addAll(declaredOf(entries.get(later)));
            }
            Set<String> allowedLower = new TreeSet<>();
            allowed.forEach(path -> allowedLower.add(path.toLowerCase(java.util.Locale.ROOT)));
            if (!nextCommit.isBlank() && !gitCommitResolvable(repositoryRoot, nextCommit)) {
                // 下一条条目自己会被判「commit 不在祖先链里」——这一段的改动集合求不出来，也不必求。
                continue;
            }
            for (String touched : filesTouchedBetween(repositoryRoot, commit, nextCommit)) {
                if (!coveredByRoots(touched)) {
                    continue;
                }
                if (!allowedLower.contains(touched.toLowerCase(java.util.Locale.ROOT))) {
                    problems.add("链条目第 " + (index + 1) + " 条之后改动过的文件没有被任何链条目声明: " + touched);
                }
            }
        }
        return problems;
    }

    /**
     * 链条目只对冻结根负责：文档、宿主实现等不在 {@link #ROOTS} 里的路径进不了清单，
     * 也就不可能出现在任何条目的 changed 里。要求它们「被声明」等于要求不可能的事。
     * 冻结根内的每一处改动仍然必须被某个条目点名，这才是链要守的东西。
     */
    static boolean coveredByRoots(String path) {
        for (String root : ROOTS) {
            if (path.equals(root) || path.startsWith(root + "/")) {
                return true;
            }
        }
        return false;
    }

    /**
     * 一条链条目**声明过**的冻结路径：{@code added} ∪ {@code changed} ∪ {@code removed}。
     *
     * <p>为什么把新增与删除也读进来：本谓词回答的是「这条路径有没有人在链条目里认领过」，
     * 而「新增一个文件」同样是一次认领——只读 {@code changed} 会让所有**新加**的测试文件
     * 永远算「没人声明」，于是每加一个用例都要么多写一条假 changed、要么这条链门禁永远红。
     * 真实形态：seq 197 之后新加的 `src/test/java/com/example/**` 与 `CapabilityGapOwnershipTest`
     * 全被判成「改动过的文件没有被任何链条目声明」，而它们其实都写在各自链条目的 {@code added} 里。
     *
     * <p>写端（{@link #undeclaredTouchedPaths}）与读端（{@link #chainGitProblems}）共用这一个谓词：
     * 两处各写一份时，重算只认领写端认为该认领的路径，而读端按另一份口径判红——那种红永远修不掉。
     */
    private static List<String> declaredOf(JsonNode entry) {
        List<String> declared = new ArrayList<>();
        for (String field : List.of("added", "changed", "removed")) {
            entry.path(field).forEach(node -> declared.add(node.asText()));
        }
        return List.copyOf(declared);
    }

    /**
     * 锚点提交里某个文件的内容哈希（不存在返回空）。
     *
     * <p>「不存在」由 {@link #gitListedPath} 先回答：读内容那条 git 命令对不存在的路径也返回非零退出码，
     * 与「缺对象、或浅克隆里没有那个提交」长得一模一样；直接按退出码折成 empty，会让浅克隆被写成
     * 「锚点提交里没有清单」——一句听起来像事实的错话。
     */
    static Optional<String> gitShowSha256(Path repositoryRoot, String commit, String path) {
        if (gitListedPath(repositoryRoot, commit, path).isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(sha256Hex(gitRaw(repositoryRoot, "show", commit + ":" + path)));
    }

    /** git 的字节输出（不做 strip，供哈希这类「原样比较」的场合用）；非零退出直接抛。 */
    private static byte[] gitRaw(Path repositoryRoot, String... arguments) {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(arguments));
        try {
            Process process = new ProcessBuilder(command)
                    .directory(repositoryRoot.toFile())
                    .redirectErrorStream(true)
                    .start();
            byte[] bytes = process.getInputStream().readAllBytes();
            int status = process.waitFor();
            if (status != 0) {
                throw new IllegalStateException("git 退出码 " + status + "（" + String.join(" ", arguments)
                        + "）——不是「没有内容」，是命令没跑成。输出："
                        + new String(bytes, StandardCharsets.UTF_8));
            }
            return bytes;
        } catch (IOException error) {
            throw new IllegalStateException("无法执行 git: " + command, error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("执行 git 时被中断: " + command, error);
        }
    }

    private static boolean isSymlink(Path repositoryRoot, String commit, String path) {
        return gitListedPath(repositoryRoot, commit, path).map(line -> line.startsWith("120000")).orElse(false);
    }

    /**
     * {@code from} 与 {@code to} 两棵树之间不一样的文件（{@code --no-renames}，净差异）。
     *
     * <p><b>为什么问的是「两棵树直差」，不是「谁是我后代」。</b>这里要回答的问题是「这一段改了什么」，
     * 而 {@code git diff --name-only --no-renames <from> <to>} 正是这句话的定义：与提交拓扑无关，
     * 只比两个时点的树。旧写法先取 {@code rev-list --ancestry-path from..to} 再逐提交 {@code diff-tree}，
     * 那是在问「哪些提交同时是我的后代」——一旦分支从<b>更早的基点</b>切出去、之后才把 main 合进来，
     * 它自己的提交就不是 {@code from} 的后代，整段被过滤掉；合并提交按 {@code diff-tree} 的缺省形态又不输出
     * 差异。两道口径叠在一起，<b>一个真的改过冻结面的文件可以完全不进门禁视野</b>
     * （实测形态：PR #428 的 {@code ModByteResidueGateTest.java}，{@code rev-list --ancestry-path} 3 笔
     * vs {@code rev-list} 22 笔，CI 却是绿的）。
     *
     * <p>直差同时保住了旧写法想避免的那件事：旁支上「改出去又改回来」的净零改动，两棵树相同，不会出现。
     * 因此「落后于 main 的 PR 被旁支净零提交顶红」不会回来——那是 2026-12-04 `#100` 的形态，
     * 由 {@code ChainSegmentScopeTest} 钉着。
     *
     * <p>不用 {@code from...to}（三点）：三点是「{@code merge-base(from,to)..to}」，会把 {@code from}
     * 之后 main 侧的改动整个排除掉，于是又变成只看得见一条线。
     *
     * <p>{@code from} 解析不到时的处理沿用既有：{@link #gitOutput} 见非零退出码就抛，
     * 不把「命令没跑成」折成空集。{@code from.equals(to)} 直接返回空集。
     */
    static List<String> filesTouchedBetween(Path repositoryRoot, String from, String to) {
        if (from.equals(to)) {
            return List.of();
        }
        String text = gitOutput(repositoryRoot, "diff", "--name-only", "--no-renames", from, to);
        Set<String> files = new TreeSet<>();
        for (String name : text.split("\\R")) {
            if (!name.isBlank()) {
                files.add(name.trim());
            }
        }
        return List.copyOf(files);
    }

    /**
     * 删除必须被点名（第九轮 F4）：`removed` 非空时，每个被删文件都要在
     * {@code records/roundN/removal-*.json} 里被字段级点名，且登记的是它在清单里的原始哈希。
     */
    static void requireRemovalDeclarations(
            Path repositoryRoot, List<String> removed, Map<String, String> previousHashes) throws IOException {
        if (removed.isEmpty()) {
            return;
        }
        Map<String, String> declared = new LinkedHashMap<>();
        Path records = repositoryRoot.resolve("records");
        if (Files.isDirectory(records)) {
            List<Path> files = new ArrayList<>();
            try (Stream<Path> walk = Files.walk(records)) {
                walk.filter(path -> path.getFileName().toString().startsWith("removal-"))
                        .filter(path -> path.toString().endsWith(".json"))
                        .sorted()
                        .forEach(files::add);
            }
            for (Path file : files) {
                for (JsonNode entry : JsonSchemaLite.readJson(file).path("removed")) {
                    declared.put(entry.path("path").asText(""), entry.path("sha256").asText(""));
                }
            }
        }
        List<String> problems = new ArrayList<>();
        for (String path : removed) {
            String registered = previousHashes.getOrDefault(path, "");
            String declaredSha = declared.get(path);
            if (declaredSha == null) {
                problems.add(path + "（没有被任何 records/roundN/removal-*.json 点名）");
            } else if (!declaredSha.equals(registered)) {
                problems.add(path + "（删除声明里的哈希 " + declaredSha + " 与清单登记的 " + registered + " 不一致）");
            }
        }
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(
                    "删除冻结文件必须先有删除声明（records/roundN/removal-*.json，逐条写明路径与清单登记的原始哈希）: "
                            + problems);
        }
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
    static void requireNoRecordRewrites(Path repositoryRoot, List<String> changedPaths) throws IOException {
        List<String> offenders = new ArrayList<>();
        for (String path : changedPaths) {
            if (path.startsWith("records/") && isDecisionRecord(repositoryRoot.resolve(path))) {
                offenders.add(path);
            }
        }
        if (!offenders.isEmpty()) {
            throw new IllegalArgumentException("records/** 只增不改（零例外）：这些既有决策记录被就地改写: " + offenders
                    + "；勘误请新增 recordType=AMENDMENT 的记录，而不是改写历史文件");
        }
    }

    /**
     * 只有**决策记录**（带 recordType 的 JSON：REJ/REG/MON/AMD/REM）受「只增不改」约束。
     * records/ 下还有派生产物（例如真实制品 trace），它们的内容由重算与对应用例负责，
     * 不属于「历史结论」——把它们也锁死只会让重算永远无法更新自己的输出。
     */
    private static boolean isDecisionRecord(Path file) {
        if (!Files.isRegularFile(file) || !file.toString().endsWith(".json")) {
            return false;
        }
        try {
            return !JsonSchemaLite.readJson(file).path("recordType").asText("").isEmpty();
        } catch (IOException error) {
            throw new IllegalStateException("记录文件无法解析，拒绝在解析失败上继续重算: " + file, error);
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
            Path repositoryRoot,
            String version,
            Path manifest,
            Path anchor,
            LastChange lastChange,
            String commit,
            String parentCommit,
            List<String> added,
            List<String> changed,
            List<String> removed)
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
        entry.put("seq", entries.size());
        entry.put("version", version);
        entry.put("manifestSha256", sha256Hex(Files.readAllBytes(manifest)));
        entry.put("anchorSha256", sha256Hex(Files.readAllBytes(anchor)));
        entry.put("previousEntrySha256", previousEntry);
        entry.put("commit", commit);
        entry.put("parentCommit", parentCommit);
        // 三个数组都要写出来：理由文本早就写着「新增 5 项」，而条目里从来没有 added，
        // 读账的人只能看见 changed ——那是自述与事实不一致，只不过发生在我们自己的账本里。
        // 旧条目缺这三个字段之一，语义就是「那一轮没有这一栏」，不回填、不重算（链只许 append）。
        ArrayNode addedNode = entry.putArray("added");
        new TreeSet<>(added).forEach(addedNode::add);
        ArrayNode changedNode = entry.putArray("changed");
        new TreeSet<>(changed).forEach(changedNode::add);
        ArrayNode removedNode = entry.putArray("removed");
        new TreeSet<>(removed).forEach(removedNode::add);
        entry.put("reason", lastChange.reason());
        Files.writeString(chainFile, toJsonLf(mapper, root) + "\n");
        return chainFile;
    }

    /** 链条目的指纹：只取哈希相关字段，理由文本变化不影响串联。 */
    static byte[] entryFingerprint(com.fasterxml.jackson.databind.JsonNode entry) {
        StringBuilder changed = new StringBuilder();
        entry.path("changed").forEach(node -> changed.append(node.asText()).append(','));
        String text = entry.path("seq").asInt(0)
                + "|" + entry.path("version").asText("")
                + "|" + entry.path("manifestSha256").asText("")
                + "|" + entry.path("anchorSha256").asText("")
                + "|" + entry.path("previousEntrySha256").asText("")
                + "|" + entry.path("commit").asText("")
                + "|" + entry.path("parentCommit").asText("")
                + "|" + changed;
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

    /** 账本自身：清单、锚文件、重算链都不进清单，否则会自指（清单把自己算进自己）。 */
    public static final Set<String> LEDGER_PATHS = Set.of(MANIFEST_PATH, ANCHOR_PATH, CHAIN_PATH);

    static Map<String, String> hashTree(Path repositoryRoot) throws IOException {
        Map<String, String> hashes = new TreeMap<>();
        for (String root : ROOTS) {
            Path absolute = repositoryRoot.resolve(root);
            for (Path file : filesUnder(absolute)) {
                String relative = repositoryRoot.relativize(file).toString().replace('\\', '/');
                if (LEDGER_PATHS.contains(relative)) {
                    continue;
                }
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

    /**
     * 收件范围：<b>能影响判决或影响证据的文件</b>。两样都不沾的文件才该排除（编译产物、日志、缓存）。
     *
     * <p>`.tsv` 是 2026-12-02 补进来的：`src/test/resources/version-tables/stub/*.tsv` 是喂宿主索引探针的
     * 版本表夹具，改一个字节就能让一批用例换结论，而在它被排除的那几轮里，这样的改动门禁一个字都看不见
     * ——「被看不见的改动放行」比「多登记两项」贵得多。夹具属于证据，证据就该在清单里。
     */
    private static boolean isFreezable(Path path) {
        String name = path.getFileName().toString();
        return name.endsWith(".java")
                || name.endsWith(".json")
                || name.endsWith(".toml")
                || name.endsWith(".md")
                || name.endsWith(".txt")
                || name.endsWith(".tsv")
                // 二进制证据夹具（探针 jar）与它们的校验和：改一个字节就能让「原生包校验」的用例
                // 静默变空转，而 .sha256 本身不受保护时，钉住 jar 的那一行也就没人守了。
                // 只收这两类，不把任意二进制都拉进清单。
                || name.endsWith(".jar")
                || name.endsWith(".sha256");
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
            // 中文词按子串判（中文没有词边界）；ASCII 词按**整词**判——否则 `...SuffixTest.java` 这种真实路径
            // 会因为含有 fix 三个字母被判成「无信息措辞」，那是把路径当成空话，属于判据误报。
            boolean hit = vague.codePoints().allMatch(cp -> cp < 128)
                    ? java.util.regex.Pattern.compile("(?i)(?<![A-Za-z])" + vague + "(?![A-Za-z])").matcher(text).find()
                    : text.contains(vague);
            if (hit) {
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
