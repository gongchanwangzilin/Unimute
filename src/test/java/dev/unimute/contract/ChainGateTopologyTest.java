package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 门禁的「这一段改了什么」必须与拓扑无关：从旧基点切出去、后来才把 main 合进来的分支，
 * 它自己的提交<strong>不是</strong> {@code from} 的后代。
 *
 * <p><b>这条用例在旧实现（{@code rev-list --ancestry-path from..to} 逐提交 {@code diff-tree}）下必须红</b>：
 * 祖先链上的那一段只列「同时是 {@code from} 后代」的提交，于是本分支自己那笔（改了一个冻结根里的测试文件）
 * 被整段过滤掉；合并提交本身按 {@code diff-tree} 的缺省形态又不输出差异。两道口径叠加起来，
 * <b>一个真实改过冻结面的文件可以完全不进门禁视野</b>（实测形态：PR #428 的
 * {@code src/test/java/dev/unimute/host/ModByteResidueGateTest.java}，3 笔 vs 22 笔那一次）。
 *
 * <p>新实现问的是另一件事：{@code git diff --name-only --no-renames <from> <to>}——两棵树之间哪些文件不一样。
 * 它不看谁是谁的后代，因此这一笔照样在集合里；而「改出去又改回来」的净零改动仍然不出现（两棵树相同）。
 */
class ChainGateTopologyTest {

    /** 本分支带来的冻结根文件（`src/test/` 在冻结根里）。 */
    private static final String BRANCH_FILE = "src/test/java/dev/unimute/PrGateTopologyTest.java";

    @Test
    void aBranchCutFromAnOlderBaseStillContributesItsFiles(@TempDir Path directory) throws Exception {
        Path home = isolatedHome(directory);
        Path repo = Files.createDirectories(directory.resolve("repo"));

        git(repo, home, "init");
        write(repo, "build.gradle", "// 冻结面 v1\n");
        write(repo, "contracts/frozen-files.json", "{\n  \"files\" : [ ]\n}\n");
        String olderBase = commit(repo, home, "older base");

        // main 侧继续往前走一笔：这一笔就是链条目锚定的那个提交（from）。
        write(repo, "build.gradle", "// 冻结面 v2\n");
        String from = commit(repo, home, "main: 上一次冻结时的 HEAD");

        // 本分支从**更早的基点**切出去，之后才把 main 合进来 —— 它的提交不是 from 的后代。
        git(repo, home, "checkout", "-b", "pr", olderBase);
        write(repo, BRANCH_FILE, "// 本分支带来的门禁用例\n");
        String branchCommit = commit(repo, home, "pr: 冻结根里加一个测试文件");
        git(repo, home, "checkout", "main");
        git(repo, home, "merge", "--no-ff", "-m", "merge pr into main", "pr");
        String merge = git(repo, home, "rev-parse", "HEAD");
        assertEquals(3, git(repo, home, "rev-list", "--parents", "-n", "1", merge).split(" ").length,
                "夹具的 HEAD 必须是合成合并提交（自身 + 两个父提交），否则测不到 PR 的拓扑");

        // 先钉住「旧判据为什么看不见它」，否则「旧实现会红」就成了一句没有证据的话。
        String ancestryPath = git(repo, home, "rev-list", "--ancestry-path", from + ".." + merge);
        assertFalse(ancestryPath.contains(branchCommit), "本分支那笔提交不是 from 的后代：祖先链上的一段不含它");
        String wholeRange = git(repo, home, "rev-list", from + ".." + merge);
        assertTrue(wholeRange.contains(branchCommit), "而 from..merge 的全集里确实有它（旧判据把它过滤掉了）");

        List<String> touched = ContractFreezer.filesTouchedBetween(repo, from, merge);

        assertTrue(touched.contains(BRANCH_FILE), () -> "本分支改过的冻结根文件必须在改动的集合里: " + touched);
        assertFalse(touched.contains("build.gradle"), "main 侧那两笔净变化为零，不属于这一段的账: " + touched);
    }

    /** 隔离的 git 身份：夹具要提交，但不许碰机器上任何人的身份，也不受别人 gpgsign/hooksPath 影响。 */
    private static Path isolatedHome(Path directory) throws IOException {
        Path home = Files.createDirectories(directory.resolve("home"));
        Files.writeString(
                home.resolve(".gitconfig"),
                String.join("\n",
                        "[user]",
                        "\tname = chain topology fixture",
                        "\temail = chain-topology@fixture.invalid",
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

    private static String git(Path repo, Path home, String... arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(arguments));
        ProcessBuilder builder = new ProcessBuilder(command).directory(repo.toFile()).redirectErrorStream(true);
        Map<String, String> environment = builder.environment();
        environment.put("HOME", home.toString());
        environment.put("GIT_CONFIG_NOSYSTEM", "1");
        environment.put("GIT_CONFIG_GLOBAL", home.resolve(".gitconfig").toString());
        for (String key : List.of("GIT_AUTHOR_NAME", "GIT_AUTHOR_EMAIL", "GIT_COMMITTER_NAME", "GIT_COMMITTER_EMAIL")) {
            environment.remove(key);
        }
        Process process = builder.start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int status = process.waitFor();
        if (status != 0) {
            throw new IllegalStateException("git " + String.join(" ", arguments) + " 退出码 " + status + "：" + output);
        }
        return output.strip();
    }
}
