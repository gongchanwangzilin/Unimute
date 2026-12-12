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
 * 对外码表契约（{@code docs/codes-contract.json}）的守门用例。
 *
 * <p>六个方向，缺一个这份表就会静默分叉成第二套词表：
 *
 * <ol>
 *   <li><b>覆盖</b>：{@code CodeLabels} 里每个码都在文件里，一个不少;</li>
 *   <li><b>四栏齐全</b>：每条都带 code / category / player / fix，空值不算有;</li>
 *   <li><b>字节相等</b>：仓内文件必须与 {@link CodesContractExport#json()} 逐字节相同;</li>
 *   <li><b>版本与内容自洽</b>：history 里本版本的 sha256 必须等于当前内容（改了文案不 bump 版本，这条红）;</li>
 *   <li><b>反向</b>：内容没变却 bump 版本也会被拒;</li>
 *   <li><b>下游自证</b>：只按契约里 {@code canonical} 那句描述重算，必须等于文件里的 sha256。</li>
 * </ol>
 */
class CodesContractTest {

    private static final Path CONTRACT = Path.of(CodesContractExport.PATH);

    /** 1) 表 → 文件：一个码都不能少。 */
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

    /** 3) 字节相等：改了表必须重新生成，否则文件与代码分叉。 */
    @Test
    void committedFileIsExactlyTheGeneratedText() throws IOException {
        assertTrue(Files.isRegularFile(CONTRACT),
                "缺少 " + CodesContractExport.PATH + "：对外码表是契约产物，release 打包要收它");
        assertEquals(CodesContractExport.json(), Files.readString(CONTRACT, StandardCharsets.UTF_8),
                "码表与产物不一致：改了 CodeLabels 就必须重新生成 " + CodesContractExport.PATH);
    }

    /** 4) + 5) 版本与内容自洽：当前标签 × 已提交文件必须无问题。 */
    @Test
    void committedContractMatchesCurrentLabelsAndHistory() throws IOException {
        List<String> problems = CodesContractExport.validateCommitted(CONTRACT, allLabels());
        assertTrue(problems.isEmpty(), "对外契约自检失败：" + problems);
    }

    /**
     * 反向：改任意一条文案而不 bump 版本 → 必须失败。
     *
     * <p>这是这份契约存在的意义：玩家看到的那句话变了，而 IDE / 文档还按旧版本缓存，两边说的就不是一件事。
     * 用例故意只加一个空格，证明「只改措辞」也拦得住。
     */
    @Test
    void changingAnyWordingWithoutBumpingTheVersionIsRejected() throws IOException {
        JsonNode file = new JsonMapper().readTree(Files.readString(CONTRACT, StandardCharsets.UTF_8));
        List<CodesContractExport.History> history = new ArrayList<>();
        for (JsonNode entry : file.path("history")) {
            history.add(new CodesContractExport.History(
                    entry.path("version").asInt(), entry.path("sha256").asText()));
        }
        List<CodeLabels.Label> mutated = new ArrayList<>(allLabels());
        CodeLabels.Label first = mutated.get(0);
        mutated.set(0, new CodeLabels.Label(
                first.code(), first.owner(), first.player() + " ", first.fix(), first.clause()));

        List<String> problems = CodesContractExport.validate(file.path("version").asInt(), history, mutated);
        assertFalse(problems.isEmpty(), "只改文案、没 bump 版本，必须被拒（当前实现放过了）");
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("没 bump")),
                "拒绝理由要说清是「版本没 bump」：" + problems);
    }

    /**
     * 6) 下游自证：只按契约里 {@code canonical} 那句描述重算一遍，必须等于文件里的 {@code sha256}。
     *
     * <p>这条不读我们的实现——它照文档做，证明「别人拿着这份文件也能验证它自己」。
     */
    @Test
    void canonicalShaMatchesTheDocumentedAlgorithm() throws IOException {
        JsonNode root = new JsonMapper().readTree(Files.readString(CONTRACT, StandardCharsets.UTF_8));
        StringBuilder canonical = new StringBuilder();
        for (JsonNode entry : root.path("entries")) {
            canonical.append(entry.path("code").asText("")).append('\t')
                    .append(entry.path("category").asText("")).append('\t')
                    .append(entry.path("player").asText("")).append('\t')
                    .append(entry.path("fix").asText("")).append('\n');
        }
        assertEquals(root.path("sha256").asText(""), sha256Hex(canonical.toString()),
                "按 canonical 描述重算的 sha256 与文件里的不同：文件与它自己的说明对不上");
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
        JsonNode root = new JsonMapper().readTree(Files.readString(CONTRACT, StandardCharsets.UTF_8));
        root.path("entries").forEach(entries::add);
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
