package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 多版本档案（{@code minecraftVersions}）的护栏。
 *
 * <p>为什么要这张表：我们的目标版本先做 1.20.1，但 26.1 起 Minecraft 换了编号（年.丢.修补）并且不再混淆——
 * 「客户端 jar 有没有映射表」「需不需要重映射」这两件事在版本之间**不一样**。把这两件事写成两个枚举值，
 * 才不会出现「拿着 1.20.1 的中间命名空间去读一个 26.1 的 jar，然后报告说模组的类不存在」。
 *
 * <p>三条不许退的边界：
 * <ol>
 *   <li>{@code clientMappings: absent} 是**合法态**（去混淆版本本该没有表）。把它与「表丢了」折成一个值，
 *       就没法区分「这一版不需要」和「我们没拿到」——那正是本项目反复踩的那个坑。</li>
 *   <li>{@code remap} 只有 {@code required} / {@code identity} 两个值。第三个值在消费方没有分支，
 *       加了就是「定义了没人消费」。</li>
 *   <li>版本号只有一个来源：这里的行与 {@code identities[id=minecraft].knownVersions} 必须一一对应。</li>
 * </ol>
 */
class MinecraftVersionTableTest {

    private static final Path TABLE = Path.of("contracts", "version-identity.json");

    /** UNIM-9 定的 9 个实质键；少一个就是少一种形态，多一个就是没人消费的字段。 */
    private static final List<String> ROW_KEYS = List.of(
            "version",
            "versionSyntax",
            "clientNamespace",
            "memberNamespace",
            "identitySource",
            "remap",
            "clientMappings",
            "entrypointContracts",
            "shimSurface");

    private static final List<String> REMAP_VALUES = List.of("required", "identity");
    private static final List<String> CLIENT_MAPPINGS_VALUES = List.of("present", "absent");
    private static final List<String> BASIS_VALUES = List.of("measured", "unverified");

    private static com.fasterxml.jackson.databind.JsonNode versions(com.fasterxml.jackson.databind.JsonNode root) {
        var block = root.path("minecraftVersions");
        assertFalse(block.isMissingNode(),
                "契约缺 minecraftVersions：多版本形态无处登记，26.1 的「不混淆」就只能硬编码进代码里");
        return block.path("rows");
    }

    @Test
    void everyRowCarriesAllNineKeysAndSaysWhichVersionItDescribes() throws IOException {
        var rows = versions(JsonSchemaLite.readJson(TABLE));
        assertTrue(rows.size() >= 2, () -> "至少要有 1.20.1 与 26.1 两行，实际: " + rows.size());
        Set<String> seen = new LinkedHashSet<>();
        for (var row : rows) {
            String version = row.path("version").asText("");
            assertTrue(seen.add(version), () -> "版本行重复登记: " + version);
            for (String key : ROW_KEYS) {
                String value = row.path(key).asText("");
                assertFalse(value.isBlank(), () -> "版本行 " + version + " 缺键或留空: " + key
                        + "（9 个实质键每个都得答，答不出就是没实现）");
            }
        }
        assertTrue(seen.containsAll(List.of("1.20.1", "26.1")),
                () -> "已知版本清单必须同时含 1.20.1 与 26.1，实际: " + seen);
    }

    /** 两个枚举只许出现规定的值；`absent` 与 `identity` 必须是存在的合法态，不许被折成空串或 null。 */
    @Test
    void remapAndClientMappingsUseOnlyTheirDeclaredValues() throws IOException {
        for (var row : versions(JsonSchemaLite.readJson(TABLE))) {
            String version = row.path("version").asText("");
            String remap = row.path("remap").asText("");
            String mappings = row.path("clientMappings").asText("");
            assertTrue(REMAP_VALUES.contains(remap),
                    () -> "版本行 " + version + " 的 remap 只许 " + REMAP_VALUES + "，实际: " + remap);
            assertTrue(CLIENT_MAPPINGS_VALUES.contains(mappings),
                    () -> "版本行 " + version + " 的 clientMappings 只许 " + CLIENT_MAPPINGS_VALUES
                            + "，实际: " + mappings);
        }
    }

    /** 去混淆版本就是 `absent + identity`：没有表，也不需要重映射。这一对是整张表存在的理由。 */
    @Test
    void theUnobfuscatedVersionDeclaresAbsentMappingsAndIdentityRemap() throws IOException {
        var rows = versions(JsonSchemaLite.readJson(TABLE));
        var found = new ArrayList<String>();
        for (var row : rows) {
            if (!row.path("version").asText("").equals("26.1")) {
                continue;
            }
            found.add("26.1");
            assertEquals("absent", row.path("clientMappings").asText(""),
                    "26.1 起客户端 jar 不再混淆（Mojang 2026-03-24 发布说明），这一行必须是 absent："
                            + "写成 present 会让「表丢了」与「本该没有」再次分不开");
            assertEquals("identity", row.path("remap").asText(""),
                    "没有混淆名就没有可重映射的对象，26.1 必须是 identity");
        }
        assertEquals(List.of("26.1"), found, "26.1 那一行必须恰好登记一次");
    }

    /** 我们的目标版本是 1.20.1：它必须是 `present + required`，并且是唯一 basis=measured 的一行。 */
    @Test
    void theTargetVersionIsMeasuredAndEveryOtherRowSaysUnverified() throws IOException {
        int measured = 0;
        for (var row : versions(JsonSchemaLite.readJson(TABLE))) {
            String version = row.path("version").asText("");
            String basis = row.path("basis").asText("");
            assertTrue(BASIS_VALUES.contains(basis),
                    () -> "版本行 " + version + " 的 basis 只许 " + BASIS_VALUES + "，实际: " + basis);
            if (basis.equals("measured")) {
                measured++;
                assertEquals("1.20.1", version,
                        () -> "我们只实测过 1.20.1；" + version + " 声称 measured 就是在编数字");
                assertEquals("present", row.path("clientMappings").asText(""),
                        "1.20.1 的客户端 jar 是以混淆名发布的，映射表必须 present");
                assertEquals("required", row.path("remap").asText(""), "1.20.1 必须重映射");
            } else {
                String detail = row.path("basisDetail").asText("");
                assertTrue(detail.strip().length() >= 20,
                        () -> "版本行 " + version + " 标了 unverified，就必须写清依据是什么公告、为什么没实测: " + detail);
            }
        }
        assertEquals(1, measured, "恰好一行可以是 measured（目标版本），其余一律 unverified");
    }

    /** 版本号只有一个来源：行与 identities[id=minecraft].knownVersions 必须一一对应，多一样少一样都是两份真相。 */
    @Test
    void knownVersionsPointAtExactlyTheseRows() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        Set<String> rowVersions = new LinkedHashSet<>();
        for (var row : versions(root)) {
            rowVersions.add(row.path("version").asText(""));
        }
        Set<String> known = new LinkedHashSet<>();
        boolean minecraftSeen = false;
        for (var entry : root.path("identities")) {
            if (!entry.path("id").asText("").equals("minecraft")) {
                continue;
            }
            minecraftSeen = true;
            var listed = entry.path("knownVersions");
            assertTrue(listed.isArray(), "identities[id=minecraft] 必须带 knownVersions 数组");
            for (var v : listed) {
                known.add(v.asText(""));
            }
            assertEquals(minecraftVersionsOf(entry), entry.path("version").asText(""),
                    "knownVersions 必须含当前目标版本（回答用的那个号），否则「我们知道哪些版本」与「我们答哪个版本」两处打架");
        }
        assertTrue(minecraftSeen, "identities 里没有 minecraft 这一条");
        assertEquals(rowVersions, known,
                () -> "knownVersions 与 minecraftVersions 的行必须一一对应；现在行=" + rowVersions + " 清单=" + known);
    }

    private static String minecraftVersionsOf(com.fasterxml.jackson.databind.JsonNode entry) {
        // 这条只在断言里用：目标版本那行必然在清单里，取不到就当空串，让上面的断言原样报出两边内容。
        for (var v : entry.path("knownVersions")) {
            if (v.asText("").equals(entry.path("version").asText(""))) {
                return v.asText("");
            }
        }
        return "";
    }

    /** 表本身要写清「不参与区间求值」：这条规则写在数据里，才不会有人拿 26.1 的号去比区间。 */
    @Test
    void theBlockSaysItDoesNotTakePartInRangeEvaluation() throws IOException {
        var block = JsonSchemaLite.readJson(TABLE).path("minecraftVersions").path("note").asText("");
        assertTrue(block.contains("不参与区间求值"),
                () -> "minecraftVersions 的说明必须写明它不参与区间求值（否则 26.1 会被拿去比区间）: " + block);
        assertTrue(block.contains("absent"),
                () -> "说明必须点明 clientMappings 的 absent 是合法态，不许与「表丢了」折起来: " + block);
    }
}
