package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 历史改写边界自身的护栏。
 *
 * <p>边界存在的理由是「早期分支重写之后旧锚点解析不到真实提交」——它豁免的是<strong>已声明报废的那一段</strong>，
 * 不是豁免一切。所以边界必须满足四条，否则它就从「声明」变成「后门」：
 *
 * <ol>
 *   <li>理由是人能读懂的说明，且点名被豁免的具体链条目与提交；
 *   <li>边界序号落在「有条目、且不是全部条目」的区间里——把整条链都划进边界等于关掉这道门禁；
 *   <li>最后一条链条目必须在边界之后，否则边界之后一个需要校验的条目都不剩；
 *   <li>边界之后的条目必须真的逐条通过 git 对象校验。
 * </ol>
 *
 * <p>按主导者 2026-11-29 的裁决，这里不再加任何自我防护（不许红着追加、不限边界数量、不再校验边界本身）：
 * 能提交边界条目的人本来就能删掉这条用例，那类防护的收益是零。
 */
class ChainRewriteBoundaryTest {

    private static final Path REPOSITORY_ROOT = Path.of("").toAbsolutePath();

    @Test
    void boundaryOnlyExemptsTheEntriesBeforeItAndExplainsWhy() throws IOException {
        var root = JsonSchemaLite.readJson(REPOSITORY_ROOT.resolve(ContractFreezer.CHAIN_PATH));
        var entries = root.path("entries");
        int count = entries.size();
        assertTrue(count > 0, "重算链不能为空");

        var rewrite = root.path("historyRewrite");
        int boundary = rewrite.path("atEntrySeq").asInt(0);
        String reason = rewrite.path("reason").asText("");

        assertTrue(reason.strip().length() >= 30, () -> "边界必须写明为什么，实际理由是: " + reason);
        assertTrue(
                reason.contains("9586a4b8") && reason.contains("53"),
                () -> "边界理由必须点名被豁免的链条目与提交，否则后来者无法复核: " + reason);
        assertTrue(
                reason.contains("53") && reason.contains("锚"),
                () -> "边界理由必须写清 seq 53 是与 seq 31 不同的病（清单改动之后才锚定）: " + reason);
        assertTrue(boundary >= 1, () -> "边界序号必须为正，实际: " + boundary);
        assertTrue(
                boundary < count,
                () -> "边界不能把整条链都划进去（等于关掉这道门禁）：边界 " + boundary + "，条目 " + count);

        var lastEntry = entries.get(count - 1);
        assertTrue(
                lastEntry.path("seq").asInt(0) >= boundary,
                "最后一条链条目必须在边界之后，否则边界之后没有任何条目需要校验");
        assertFalse(lastEntry.path("commit").asText("").isEmpty(), "最后一条链条目必须带 commit");
    }

    @Test
    void realChainHasNoProblemsLeftAfterTheBoundary() throws IOException {
        assertEquals(
                List.of(),
                ContractFreezer.chainGitProblems(REPOSITORY_ROOT),
                "边界之后的链条目必须逐条通过 git 对象校验：祖先关系、清单哈希绑定、改动集合");
    }
}
