package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.failure.CodeLabels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * {@code docs/refusal-codes.json} 的守门用例：机器可读码表不许成为第二套词表。
 *
 * <p>三个方向，缺一个这份文件就会静默分叉：
 *
 * <ol>
 *   <li><b>表 → JSON</b>：{@link CodeLabels} 里每个码都必须出现在 JSON 里。缺一个，IDE 侧就取不到那句中文，
 *       而日志里那句话还在——同一个码两处说法；</li>
 *   <li><b>JSON → 表</b>：JSON 里每个码都必须能在表里查到。多一个，就是有人在别处手写了词条；</li>
 *   <li><b>字节相等</b>：仓内文件必须与 {@link RefusalCodesExport#json()} 逐字节相同。改了表却不重新生成，
 *       这一条会红——它是唯一能拦住「表动过、产物没动」的检查。</li>
 * </ol>
 */
class RefusalCodesExportTest {

    private static final Path REFUSAL_CODES = Path.of(RefusalCodesExport.PATH);

    @Test
    void everyLabelledCodeIsExported() throws Exception {
        Set<String> exported = exportedCodes();
        Set<String> missing = new TreeSet<>(new LinkedHashSet<>(CodeLabels.all()));
        missing.removeAll(exported);
        assertTrue(missing.isEmpty(), "这些码在码表里有标签、却没进 refusal-codes.json：" + missing);
    }

    @Test
    void everyExportedCodeResolvesInTheTable() throws Exception {
        Set<String> extra = new TreeSet<>();
        for (String code : exportedCodes()) {
            if (CodeLabels.of(code).isEmpty()) {
                extra.add(code);
            }
        }
        assertTrue(extra.isEmpty(), "refusal-codes.json 里这些码在 CodeLabels 里不存在（手写词条？）：" + extra);
    }

    @Test
    void committedFileIsExactlyTheGeneratedText() throws Exception {
        assertTrue(Files.isRegularFile(REFUSAL_CODES),
                "缺少 " + RefusalCodesExport.PATH + "：它是码表的机器可读产物，release 打包要收它");
        String committed = Files.readString(REFUSAL_CODES, StandardCharsets.UTF_8);
        assertEquals(RefusalCodesExport.json(), committed,
                "码表与产物不一致：改了 CodeLabels 就必须重新生成 " + RefusalCodesExport.PATH);
    }

    @Test
    void everyEntryCarriesTheFiveFields() throws Exception {
        JsonNode root = new ObjectMapper().readTree(Files.readString(REFUSAL_CODES, StandardCharsets.UTF_8));
        JsonNode entries = root.path("entries");
        assertTrue(entries.isArray() && entries.size() > 0, "entries 必须是非空数组");
        for (JsonNode entry : entries) {
            for (String field : new String[] {"code", "kind", "category", "clause", "zh_hint"}) {
                assertTrue(entry.hasNonNull(field), "条目缺字段 " + field + "：" + entry);
                assertFalse(entry.path(field).asText().isBlank(), "字段 " + field + " 是空白：" + entry);
            }
            assertTrue(entry.path("kind").asText().equals("gap") || entry.path("kind").asText().equals("refusal"),
                    "kind 只有 gap / refusal 两种取值：" + entry);
        }
    }

    private static Set<String> exportedCodes() throws Exception {
        JsonNode root = new ObjectMapper().readTree(Files.readString(REFUSAL_CODES, StandardCharsets.UTF_8));
        Set<String> codes = new LinkedHashSet<>();
        for (JsonNode entry : root.path("entries")) {
            codes.add(entry.path("code").asText());
        }
        return codes;
    }
}
