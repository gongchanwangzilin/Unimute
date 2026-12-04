package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 链条目的「改动集合」只对自己这条线负责。
 *
 * <p>这道判据曾按 {@code rev-list 末端条目commit..HEAD} 取分母。PR 的 CI 跑在 {@code refs/pull/<n>/merge}
 * 上，HEAD 是合成合并提交，它的历史里带着 base（main）在上次冻结之后走过的提交；那些提交不是末端条目的后代，
 * 落在另一条线上，却整个落进 {@code from..HEAD} 的补集里。于是<b>任何落后于 main 的 PR 都会假红</b>——
 * 2026-12-04 的 `#100` 就是这么被顶了一次（`链条目第 212 条之后改动过的文件没有被任何链条目声明: build.gradle`，
 * 而 main 上那几笔 {@code 95f99f3e}/{@code 87d9c83a}/{@code 29d71bed} 对 build.gradle 是净零改动）。
 *
 * <p>两条互补的判据缺一不可：只做「不红」那条，把整段校验删掉也能过；只做「红」那条，就永远长不出
 * 落后 main 的形态。所以这里一个是「旁支的净零改动不算本分段的账」，一个是「本分支真的改了未声明的冻结文件仍然要红」，
 * 夹具只差一个变量：分支提交改的那个路径在链条目里有没有声明。
 */
class ChainSegmentScopeTest {

    /** 夹具里本分支带来的文件：一个在冻结根里（`src/test`），声明不声明由用例决定。 */
    private static final String BRANCH_FILE = "src/test/java/dev/unimute/PrBranchTest.java";

    /** 夹具里本分支真的碰了、却没有任何条目声明的冻结路径（`schema/` 也是冻结根）。 */
    private static final String UNDECLARED_FILE = "schema/probe.json";

    @Test
    void aStalePullRequestIsNotBlamedForTheBasesOwnNetZeroCommits(@TempDir Path directory) throws Exception {
        Fixture fixture = fixture(directory, List.of(BRANCH_FILE), List.of(BRANCH_FILE));

        // 先钉住夹具的形态，再看判据：同一对提交，全集里有 main 那笔净零提交，祖先链上的一段里没有。
        String wholeRange = git(fixture.repo(), fixture.home(), "rev-list", fixture.from() + ".." + fixture.merge());
        String ancestryPath = git(
                fixture.repo(), fixture.home(), "rev-list", "--ancestry-path",
                fixture.from() + ".." + fixture.merge());
        assertTrue(wholeRange.contains(fixture.mainSideCommit()), "夹具必须真的把 main 那笔净零提交放进 from..HEAD");
        assertFalse(ancestryPath.contains(fixture.mainSideCommit()), "旁支提交不属于 from 之后的那一段");
        assertFalse(
                ContractFreezer.filesTouchedBetween(fixture.repo(), fixture.from(), fixture.merge())
                        .contains("build.gradle"),
                "这个分段自己没碰过 build.gradle —— 它只被旁支碰过，且净变化为零");

        assertEquals(
                List.of(),
                ContractFreezer.chainGitProblems(fixture.repo()),
                "main 上「改过又改回」的提交属于另一条线，不该算到这个分段的账上");
    }

    @Test
    void aBranchThatReallyTouchesAnUndeclaredFrozenFileIsStillReported(@TempDir Path directory) throws Exception {
        Fixture fixture = fixture(directory, List.of(UNDECLARED_FILE), List.of());

        List<String> problems = ContractFreezer.chainGitProblems(fixture.repo());
        assertTrue(
                problems.stream().anyMatch(problem -> problem.contains(UNDECLARED_FILE)),
                () -> "本分支改过、却没有任何链条目声明的冻结路径必须照旧报出来: " + problems);
    }

    /** 一次夹具：base 上一笔净零改动、本分支一笔改动；最后合并成一个合成合并提交，形如 PR 的 checkout。 */
    private record Fixture(Path home, Path repo, String from, String merge, String mainSideCommit) {}

    private static Fixture fixture(Path directory, List<String> touchedByBranch, List<String> declaredByChain)
            throws Exception {
        Path home = isolatedHome(directory);
        Path repo = Files.createDirectories(directory.resolve("repo"));
        git(repo, home, "init");

        write(repo, "build.gradle", "// 冻结面 v1\n");
        write(repo, "contracts/frozen-files.json", "{\n  \"frozenVersion\" : \"1.0.0\",\n  \"files\" : [ ]\n}\n");
        write(repo, "contracts/frozen-files.anchor.json", "{\n  \"manifest\" : \"contracts/frozen-files.json\"\n}\n");
        String base = commit(repo, home, "baseline");

        // base（main）上随后走的两笔：把 build.gradle 改出去再改回来 —— 净变化为零，但提交确实碰过冻结面。
        write(repo, "build.gradle", "// 冻结面 v2\n");
        String mainSide = commit(repo, home, "main: touch build.gradle");
        write(repo, "build.gradle", "// 冻结面 v1\n");
        commit(repo, home, "main: revert build.gradle");

        // 本分支从 baseline 分出来：先一笔普通工作，再一笔「重算那一刻」的锚点提交 —— 与真实形态一致：
        // 链条目的 commit 是 freeze 时的 HEAD，清单与锚文件的提交在它之后（artifact 那一笔）。
        git(repo, home, "checkout", "-b", "pr", base);
        write(repo, "src/test/java/dev/unimute/PrWorkTest.java", "// 本分支的工作\n");
        String from = commit(repo, home, "pr: 上一次冻结时的 HEAD");
        writeChain(repo, from, List.of());
        commit(repo, home, "pr: 落清单与锚文件（artifact 那一笔）");

        for (String path : touchedByBranch) {
            write(repo, path, "// 本分支带来的文件\n");
        }
        writeChain(repo, from, declaredByChain);
        commit(repo, home, "pr: " + String.join(" ", touchedByBranch));

        git(repo, home, "checkout", "main");
        git(repo, home, "merge", "--no-ff", "-m", "merge pr into main", "pr");
        String merge = git(repo, home, "rev-parse", "HEAD");
        assertEquals(3, git(repo, home, "rev-list", "--parents", "-n", "1", merge).split(" ").length,
                "夹具的 HEAD 必须是合成合并提交（自身 + 两个父提交），否则测不到 PR 的形态");
        return new Fixture(home, repo, from, merge, mainSide);
    }

    /**
     * 隔离出来的 git 身份与全局配置：夹具要提交，但**不许**碰机器上任何人的身份，也不许受别人
     * `commit.gpgsign`/`hooksPath` 影响。这些提交只活在临时目录里，且不带任何真实署名。
     */
    private static Path isolatedHome(Path directory) throws IOException {
        Path home = Files.createDirectories(directory.resolve("home"));
        Files.writeString(
                home.resolve(".gitconfig"),
                String.join("\n",
                        "[user]",
                        "\tname = chain scope fixture",
                        "\temail = chain-scope@fixture.invalid",
                        "[init]",
                        "\tdefaultBranch = main",
                        "[commit]",
                        "\tgpgsign = false",
                        "[advice]",
                        "\tdetachedHead = false",
                        ""),
                StandardCharsets.UTF_8);
        return home;
    }

    private static void writeChain(Path repo, String anchorCommit, List<String> declared) throws IOException {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode root = mapper.createObjectNode();
        ArrayNode entries = root.putArray("entries");
        ObjectNode entry = entries.addObject();
        entry.put("seq", 1);
        entry.put("version", "1.0.1");
        entry.put("manifestSha256", sha256(repo.resolve(ContractFreezer.MANIFEST_PATH)));
        entry.put("anchorSha256", sha256(repo.resolve(ContractFreezer.ANCHOR_PATH)));
        entry.put("previousEntrySha256", "");
        entry.put("commit", anchorCommit);
        entry.put("parentCommit", "");
        ArrayNode added = entry.putArray("added");
        for (String path : declared) {
            added.add(path);
        }
        entry.putArray("changed");
        entry.putArray("removed");
        entry.put("reason", "夹具：一条锚在基线提交上的链条目");
        write(repo, ContractFreezer.CHAIN_PATH, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root));
    }

    private static String commit(Path repo, Path home, String message) throws Exception {
        git(repo, home, "add", "-A");
        git(repo, home, "commit", "-m", message);
        return git(repo, home, "rev-parse", "HEAD");
    }

    private static void write(Path repo, String relative, String content) throws IOException {
        Path file = repo.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private static String sha256(Path file) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte value : digest) {
                hex.append(Character.forDigit((value >> 4) & 0xF, 16)).append(Character.forDigit(value & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 不可用", error);
        }
    }

    private static String git(Path repo, Path home, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).directory(repo.toFile()).redirectErrorStream(true);
        Map<String, String> environment = builder.environment();
        environment.put("HOME", home.toString());
        environment.put("GIT_CONFIG_NOSYSTEM", "1");
        environment.put("GIT_CONFIG_GLOBAL", home.resolve(".gitconfig").toString());
        // 不带任何真实署名：机器上若有这些变量，夹具会替别人签字。
        for (String key : List.of("GIT_AUTHOR_NAME", "GIT_AUTHOR_EMAIL", "GIT_COMMITTER_NAME", "GIT_COMMITTER_EMAIL")) {
            environment.remove(key);
        }
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int status = process.waitFor();
        if (status != 0) {
            throw new IllegalStateException(
                    "git " + String.join(" ", arguments) + " 退出码 " + status + "：" + output);
        }
        return output.strip();
    }
}
