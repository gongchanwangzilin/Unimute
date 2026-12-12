package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import dev.unimute.failure.CodeLabels;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 对外码表契约的守门用例。
 *
 * <p><b>全文不进仓库</b>（{@code docs/codes-contract.json} 是内容派生产物，由 CI 生成并按 commit 上传 artifact）；
 * 仓库只跟踪 {@code docs/codes-contract.sha256} 这一行指纹。所以这里的断言分两类：
 *
 * <ol>
 *   <li><b>生成器自身</b>：同输入同输出（跑两次逐字节相等）、四栏齐全、覆盖全部码;</li>
 *   <li><b>生成器与仓库指纹</b>：指纹文件必须等于生成器当前的 {@code <sha256>  <version>}；</li>
 *   <li><b>版本纪律</b>：改文案不 bump 版本要红、内容没变却 bump 也要红；</li>
 *   <li><b>下游自证</b>：只按契约里 {@code canonical} 那句描述重算 sha256，必须等于契约自己的 {@code sha256}。</li>
 * </ol>
 */
class CodesContractTest {

    private static final Path STAMP = Path.of("docs/codes-contract.sha256");

    /** 1) 覆盖：码表里每个码都在生成的全文里。 */
    @Test
    void everyLabelledCodeIsExported() throws IOException {
        Set<String> exported = new LinkedHashSet<>();
        for (JsonNode entry : entries()) {
            exported.add(entry.path("code").asText(""));
        }
        Set<String> missing = new LinkedHashSet<>(CodeLabels.all());
        missing.removeAll(exported);
        assertTrue(missing.isEmpty(), "这些码在码表里有、却没进对外契约：" + missing);
        assertEquals(CodeLabels.all().size(), exported.size(), "对外契约里的码数必须与码表一致");
    }

    /** 2) 四栏齐全：给 IDE 与文档的四栏，任何一栏空着都等于没写。 */
    @Test
    void everyEntryCarriesCodeCategoryPlayerAndFix() throws IOException {
        for (JsonNode entry : entries()) {
            String code = entry.path("code").asText("");
            for (String field : List.of("category", "player", "fix")) {
                assertFalse(entry.path(field).asText("").isBlank(),
                        "码 " + code + " 的 " + field + " 栏是空的");
            }
        }
    }

    /** 3) 同输入同输出：生成器跑两次必须逐字节相等（产物可复现，才谈得上按 sha 取件）。 */
    @Test
    void generatorIsIdempotent() {
        String first = CodesContractExport.json();
        String second = CodesContractExport.json();
        assertEquals(first, second, "生成器两次输出不同：说明它带了时间/随机/顺序噪声");
    }

    /**
     * 4) 仓库只跟踪指纹：{@code docs/codes-contract.sha256} 必须等于生成器当前的
     * {@code <sha256>  <version>}。正文不进仓库，所以这一行就是仓库能自证的唯一凭据。
     */
    @Test
    void committedStampMatchesTheGenerator() throws IOException {
        assertTrue(Files.isRegularFile(STAMP),
                "缺少 " + STAMP + "：全文不进仓库，但指纹必须进，否则没人能核对 IDE 拿到的那份是不是这一次的");
        assertEquals(CodesContractExport.stamp(), Files.readString(STAMP, StandardCharsets.UTF_8),
                "指纹与生成器不一致：改了码表就必须重新生成 " + STAMP);
    }

    /** 5) 版本与内容自洽：生成的全文 × 当前标签必须无问题。 */
    @Test
    void generatedContractSelfValidates() throws IOException {
        JsonNode root = generated();
        List<CodesContractExport.History> history = new ArrayList<>();
        for (JsonNode entry : root.path("history")) {
            history.add(new CodesContractExport.History(
                    entry.path("version").asInt(), entry.path("sha256").asText()));
        }
        List<String> problems =
                CodesContractExport.validate(root.path("version").asInt(), history, allLabels());
        assertTrue(problems.isEmpty(), "对外契约自检失败：" + problems);
    }

    /**
     * 6) 反向：改任意一条文案而不 bump 版本 → 必须失败。
     *
     * <p>这是这份契约存在的意义：玩家看到的那句话变了，而 IDE / 文档还按旧版本缓存，两边说的就不是一件事。
     */
    @Test
    void changingAnyWordingWithoutBumpingTheVersionIsRejected() throws IOException {
        JsonNode root = generated();
        List<CodesContractExport.History> history = new ArrayList<>();
        for (JsonNode entry : root.path("history")) {
            history.add(new CodesContractExport.History(
                    entry.path("version").asInt(), entry.path("sha256").asText()));
        }
        List<CodeLabels.Label> mutated = new ArrayList<>(allLabels());
        CodeLabels.Label first = mutated.get(0);
        mutated.set(0, new CodeLabels.Label(
                first.code(), first.owner(), first.player() + " ", first.fix(), first.clause()));

        List<String> problems = CodesContractExport.validate(root.path("version").asInt(), history, mutated);
        assertFalse(problems.isEmpty(), "只改文案、没 bump 版本，必须被拒（当前实现放过了）");
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("没 bump")),
                "拒绝理由要说清是「版本没 bump」：" + problems);
    }

    /** 7) 下游自证：只按契约里 {@code canonical} 那句描述重算，必须等于契约自己的 {@code sha256}。 */
    @Test
    void canonicalShaMatchesTheDocumentedAlgorithm() throws IOException {
        JsonNode root = generated();
        StringBuilder canonical = new StringBuilder();
        for (JsonNode entry : root.path("entries")) {
            canonical.append(entry.path("code").asText("")).append('\t')
                    .append(entry.path("category").asText("")).append('\t')
                    .append(entry.path("player").asText("")).append('\t')
                    .append(entry.path("fix").asText("")).append('\n');
        }
        assertEquals(root.path("sha256").asText(""), sha256Hex(canonical.toString()),
                "按 canonical 描述重算的 sha256 与契约里的不同：契约与它自己的说明对不上");
    }

    private static JsonNode generated() throws IOException {
        return new JsonMapper().readTree(CodesContractExport.json());
    }

    private static String sha256Hex(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte value : hash) {
                hex.append(String.format(Locale.ROOT, "%02x", value));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("JVM 没有 SHA-256", missing);
        }
    }

    private static List<JsonNode> entries() throws IOException {
        List<JsonNode> entries = new ArrayList<>();
        generated().path("entries").forEach(entries::add);
        return entries;
    }

    private static List<CodeLabels.Label> allLabels() {
        List<CodeLabels.Label> labels = new ArrayList<>();
        for (String code : CodeLabels.all()) {
            labels.add(CodeLabels.require(code));
        }
        return labels;
    }
}
