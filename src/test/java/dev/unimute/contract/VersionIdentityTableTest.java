package dev.unimute.contract;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.schema.JsonSchemaLite;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 版本声明表的护栏（2026-11-29 主导者定）。
 *
 * <p>模组会问「加载器是什么版本」，按唯一主导原则这个答案由我们给。答案错了两个方向都是事故：
 * **答得太低，正常模组被我们判成不兼容**（误杀，玩家以为是模组坏了）；**答得太高，本该拒的模组被放进来、
 * 在运行期崩**（后置崩溃，日志会指向与模组无关的地方）。所以每个数字都必须能说出依据——
 * 「我们实现了它那一版的什么」——说不出依据的数字就是编的，编的数字比没有数字更糟。
 *
 * <p>这张表是唯一来源：区间求值取它，兼容垫片的 {@code getVersion()} 也取它，不许两处各写一份。
 */
class VersionIdentityTableTest {

    private static final Path TABLE = Path.of("contracts", "version-identity.json");
    private static final List<String> REQUIRED_IDENTITIES =
            List.of("minecraft", "forge", "neoforge", "fabricloader", "fabric");

    private static List<String> identitiesOf(com.fasterxml.jackson.databind.JsonNode root) {
        List<String> ids = new ArrayList<>();
        for (var entry : root.path("identities")) {
            ids.add(entry.path("id").asText(""));
        }
        return ids;
    }

    @Test
    void everyIdentityWeAnswerForIsDeclaredExactlyOnce() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        List<String> ids = identitiesOf(root);

        assertEquals(REQUIRED_IDENTITIES.size(), ids.size(),
                () -> "身份数量与约定不符（一个身份一行，不许重复登记）: " + ids);
        for (String required : REQUIRED_IDENTITIES) {
            assertEquals(1, ids.stream().filter(required::equals).count(),
                    () -> "身份 " + required + " 必须恰好登记一次，实际: " + ids);
        }
    }

    @Test
    void everyNumberCarriesABasisAndBothFailureDirections() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        for (var entry : root.path("identities")) {
            String id = entry.path("id").asText("");
            String version = entry.path("version").asText("");
            String basis = entry.path("basis").asText("");

            assertFalse(version.isBlank(), () -> "身份 " + id + " 必须给出具体版本，不许留空");
            assertTrue(basis.strip().length() >= 20,
                    () -> "身份 " + id + " 的依据写不出「我们实现了它那一版的什么」，那这个数字就是编的: " + basis);
            assertFalse(entry.path("tooLowMeans").asText("").isBlank(),
                    () -> "身份 " + id + " 必须写清答低了的后果（误杀）");
            assertFalse(entry.path("tooHighMeans").asText("").isBlank(),
                    () -> "身份 " + id + " 必须写清答高了的后果（后置崩溃）");
        }
    }

    /**
     * 1.20.1 的 NeoForge 是 47.1.x 线（沿用 Forge 编号），21.x 是 1.21 线。
     *
     * <p>这条钉的是本表最贵的一次错误：曾把 neoforge 答成 {@code 21.1.218}，理由是「与语料里那件制品的声明下限对齐」——
     * 而那件 cloth-config 是 **1.21 线**的制品。用「语料里最大的那个数」当自己的版本，等于让模组决定我们是谁，
     * 结论是全部 NeoForge 制品按 1.21 线放行、按 1.20.1 该拒的不拒。答案表错方向，错一次污染全部制品。
     */
    @Test
    void neoforgeAnswersTheForgeLineNotTheTwentyOneLine() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        var neoforge = root.path("identities").findValues("id").stream()
                .filter(n -> n.asText("").equals("neoforge")).count();
        assertEquals(1, neoforge, "neoforge 身份必须恰好一条");
        String version = "";
        for (var entry : root.path("identities")) {
            if (entry.path("id").asText("").equals("neoforge")) {
                version = entry.path("version").asText("");
            }
        }
        final String answered = version;
        assertTrue(answered.startsWith("47.1"),
                () -> "1.20.1 的 NeoForge 是 47.1.x 线（那时还以 net.neoforged:forge 发布、沿用 Forge 编号），"
                        + "21.x 是 1.21 线。答案写成 " + answered + " 会让全部 NeoForge 制品按 1.21 放行");
    }

    /**
     * 表里答的必须是**能比较的具体版本**：区间求值只能拿具体值去比，答 {@code 47.1.x} 这种带通配的串比不了。
     * 线写在 {@code versionLine}，值写在 {@code version}，两个字段各管一件事。
     */
    @Test
    void everyAnswerIsAConcreteComparableVersion() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        for (var entry : root.path("identities")) {
            String id = entry.path("id").asText("");
            String version = entry.path("version").asText("");
            for (char forbidden : new char[] {'x', 'X', '*', '[', '(', ',', ']', ')', ' '}) {
                assertFalse(version.indexOf(forbidden) >= 0,
                        () -> "身份 " + id + " 的 version 必须是具体值（区间求值只能比具体值）：" + version
                                + "；线请写 versionLine");
            }
        }
    }

    /**
     * 每种输入格式都要有一条编号信号，并且这条信号必须能落在我们的 MC 版本上——否则「这件是不是 1.20.1」永远判不出来，
     * 判不出来就会被当成我们的缺口去拒（真的发生过：cloth-config 的 {@code [1,)} 被按 CLS-006 硬拒）。
     */
    @Test
    void everyInputFormatHasANumberingSignalThatReachesOurMinecraftVersion() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        String minecraft = "";
        for (var entry : root.path("identities")) {
            if (entry.path("id").asText("").equals("minecraft")) {
                minecraft = entry.path("version").asText("");
            }
        }
        assertFalse(minecraft.isBlank(), "minecraft 身份缺失，其它信号无从比较");
        final String mc = minecraft;
        for (String format : List.of("forge", "neoforge")) {
            boolean found = false;
            for (var signal : root.path("signals").path("numberSignals")) {
                if (!signal.path("format").asText("").equals(format)) {
                    continue;
                }
                found = true;
                boolean reaches = false;
                for (var target : signal.path("lowerBoundToTarget")) {
                    if (target.asText("").equals(minecraft)) {
                        reaches = true;
                    }
                }
                final String formatName = format;
                assertTrue(reaches,
                        () -> formatName + " 的编号信号必须有一条落在我们的 minecraft " + mc + " 上，"
                                + "否则这个格式的制品永远判不出目标版本");
            }
            assertTrue(found, () -> "格式 " + format + " 缺少编号信号");
        }
    }

    /**
     * modid 信号**单独不成立**，反例是真实语料里的复合描述符制品，必须留在表里。
     *
     * <p>yet_another_config_lib_v3-3.6.6+1.20.1-fabric.jar 是 fabric 制品，却也带一份
     * {@code META-INF/neoforge.mods.toml}，里面声明 {@code modId="neoforge"}。若有人把「出现 neoforge 这个 id ⇒ ≥1.20.2」
     * 当无条件判据，这件正常 1.20.1 模组会被判死。所以信号必须带格式作用域，反例必须留在表里——没有反例的判据，
     * 下一个读它的人一定会把它简化回无条件版。
     */
    @Test
    void neoforgeModidSignalKeepsItsScopeAndCounterexample() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        var modid = root.path("signals").path("modidSignal");
        assertEquals("neoforge", modid.path("id").asText(""), "反例属于 neoforge 的 modid 信号");
        String scope = modid.path("scope").asText("");
        assertTrue(scope.contains("格式"),
                () -> "modid 信号必须写明它只在该制品按该格式装载时成立（格式作用域）：" + scope);
        String counterexample = modid.path("counterexample").asText("");
        assertTrue(counterexample.contains(".jar"),
                () -> "modid 信号必须点名真实反例制品（否则会被简化成无条件判据）：" + counterexample);
        assertTrue(modid.path("notSufficientAlone").asBoolean(false),
                "modid 信号单独不足这条结论必须写在数据里，不能只写在文档里");
    }

    /** 读哪份描述符由**装载格式**决定，不由「哪份存在」决定——本批 45 件里 4 件同时带多份。 */
    @Test
    void descriptorIsChosenByFormatNotByPresence() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        var byFormat = root.path("signals").path("descriptorByFormat");
        assertEquals("fabric.mod.json", byFormat.path("fabric").asText(""), "fabric 格式读 fabric.mod.json");
        assertEquals("META-INF/mods.toml", byFormat.path("forge").asText(""), "forge 格式读 META-INF/mods.toml");
        assertEquals("META-INF/neoforge.mods.toml", byFormat.path("neoforge").asText(""),
                "neoforge 格式读 META-INF/neoforge.mods.toml");
        assertTrue(byFormat.path("rule").asText("").contains("装载"),
                "必须写明「先定装载格式，再读那一份描述符」这条规则");
    }

    /**
     * 区间求值要覆盖的**真实形态清单**：这些 raw 串全部来自本批 45 件制品，不是编的。
     *
     * <p>清单在这里的意义是「实现的验收面」：L2 的求值器落地后，一条用例覆盖一行，漏一种形态就是漏一种真实模组。
     * 三种结局各须出现：满足 / 不满足 / 语法坏。只有一种结局的清单等于没测。
     */
    @Test
    void theObservedRangeFormsCoverAllThreeOutcomes() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        var forms = root.path("signals").path("syntaxFormsObserved");
        assertTrue(forms.size() >= 15,
                () -> "真实形态清单太少，说明没有照着语料抄：" + forms.size());
        java.util.Set<String> outcomes = new java.util.HashSet<>();
        java.util.Set<String> formats = new java.util.HashSet<>();
        for (var form : forms) {
            String outcome = form.path("outcome").asText("");
            assertTrue(List.of("SATISFIED", "UNSATISFIED", "MALFORMED").contains(outcome),
                    () -> "结局只有三种（满足/不满足/语法坏），实际: " + outcome + " @ " + form.path("raw").asText(""));
            formats.add(form.path("format").asText(""));
            assertFalse(form.path("raw").asText("__missing__").equals("__missing__"),
                    "每行必须写出原始声明文本（含空串这一形态），不许只写结局");
            outcomes.add(outcome);
        }
        assertEquals(java.util.Set.of("SATISFIED", "UNSATISFIED", "MALFORMED"), outcomes,
                () -> "三种结局必须都出现，实际只有: " + outcomes);
        assertTrue(formats.containsAll(List.of("forge", "neoforge", "fabric")),
                () -> "三种格式都要有形态覆盖，实际: " + formats);
    }

    @Test
    void unverifiedNumbersAreMarkedAsSuch() throws IOException {
        var root = JsonSchemaLite.readJson(TABLE);
        for (var entry : root.path("identities")) {
            String id = entry.path("id").asText("");
            String basis = entry.path("basis").asText("");
            // 没有真实制品/真实 jar 验证过的数字必须自己说出来，不许让人以为已经核过。
            if (id.equals("neoforge") || id.equals("fabric") || id.equals("fabricloader")) {
                assertTrue(basis.contains("未") || basis.contains("仅"),
                        () -> "身份 " + id + " 的数字未经真实验证，依据里必须写明这一点（「未验证」/「仅用于」）: " + basis);
            }
        }
    }
}
