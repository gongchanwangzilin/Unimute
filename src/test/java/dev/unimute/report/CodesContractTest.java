package dev.unimute.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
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
import org.junit.jupiter.api.io.TempDir;

/**
 * 对外码表契约的守门用例。仓库不保留任何内容派生的契约快照（全文是 CI 产物），所以断言只落在
 * 「生成器本身」与「生成器产出的文件彼此一致」这两件事上：
 *
 * <ol>
 *   <li><b>同输入同输出</b>：跑两次逐字节相等（产物可复现，才谈得上按 sha 取件）;</li>
 *   <li><b>产物与生成器一致</b>：写出去的文件必须等于 {@link CodesContractExport#json()}，指纹等于 {@code stamp()};</li>
 *   <li><b>覆盖与四栏</b>：码表里每个码都在、四栏都不空;</li>
 *   <li><b>下游自证</b>：只按 {@code canonical} 那句描述重算 sha256，必须等于契约自己的 {@code sha256}。</li>
 * </ol>
 *
 * <p><b>没有「版本要 bump」这类用例</b>：版本由构建写入，不在代码里，别人加码不会让任何人红。
 */
class CodesContractTest {

    /** 1) 同输入同输出。 */
    @Test
    void generatorIsIdempotent() {
        assertEquals(CodesContractExport.json(), CodesContractExport.json(),
                "生成器两次输出不同：说明它带了时间/随机/顺序噪声");
    }

    /** 2) 产物与生成器一致：写出去的两份文件必须等于生成器当前输出。 */
    @Test
    void writtenArtifactsMatchTheGenerator(@TempDir Path directory) throws IOException {
        Path contract = directory.resolve(CodesContractMain.FILE_NAME);
        Path stamp = directory.resolve(CodesContractMain.STAMP_NAME);
        CodesContractMain.write(contract, stamp, "test-build");

        assertEquals(CodesContractExport.json(), Files.readString(contract, StandardCharsets.UTF_8),
                "写出去的全文与生成器不一致");
        assertEquals(CodesContractExport.stamp("test-build"), Files.readString(stamp, StandardCharsets.UTF_8),
                "指纹行与生成器不一致（指纹是下游核对全文的唯一凭据）");
    }

    /** 3a) 覆盖：码表里每个码都在生成的全文里。 */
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

    /** 3b) 四栏齐全：给 IDE 与文档的四栏，任何一栏空着都等于没写。 */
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

    /** 4) 下游自证：只按 {@code canonical} 那句描述重算，必须等于契约自己的 {@code sha256}。 */
    @Test
    void canonicalShaMatchesTheDocumentedAlgorithm() throws IOException {
        JsonNode root = CodesContractExport.parse(CodesContractExport.json());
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
        CodesContractExport.parse(CodesContractExport.json()).path("entries").forEach(entries::add);
        return entries;
    }
}
