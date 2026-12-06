package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.unimute.contract.RefusalCodesExport;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 玩家可见文案的口吻闸门（XKX-91）：主语只能是「加载器」「模组」「游戏」，不许出现第一人称。
 *
 * <p><b>为什么要有这道闸门</b>：玩家面前的是加载器这个软件，不是写它的团队。文案里出现「我们」，
 * 归因就从「哪个软件、哪个模组出了什么问题」滑成「谁出来认个错」——玩家读不出该找谁，模组作者也
 * 收不到可修的信息。2026-12-06 实测 {@code docs/refusal-codes.json} 的 125 条中文提示里有 83 条
 * 带着「我们…」；一次改完不等于以后不再长回来，所以规则要落成断言，而不是落成一次性的公共编辑。
 *
 * <p><b>扫哪几处</b>（都在玩家真的会读到的路径上）：
 *
 * <ol>
 *   <li>{@link CodeLabels} 的 <b>人话</b>（{@link CodeLabels.Label#player()}）——屏幕上那一句；</li>
 *   <li>{@link CodeLabels} 的 <b>指路</b>（{@link CodeLabels.Label#fix()}）——同一页「下一步」那一段，
 *       {@code RefusalLine} 把它原样印给玩家；</li>
 *   <li>落盘的 {@code docs/refusal-codes.json} 的 {@code zh_hint}——IDE 侧与启动器读的就是它。
 *       前两处已经覆盖生成源，这一处防的是「只手改产物」与「产物与源分叉」。</li>
 * </ol>
 *
 * <p><b>不扫哪些</b>：内部 javadoc、注释、交接纸、证据段与诊断串。那些是给开发者读的，
 * 在里面写「我们」是正常的；把闸门铺到那里只会迫使人改注释，换不来一句玩家读得懂的话。
 *
 * <p><b>为什么要带反例</b>：只做正例的闸门，通常是从没触发过的那一边——它绿着，也可能是因为它根本没在扫。
 * 所以这里另有一条用例，故意塞四句第一人称，要求闸门逐句点名。
 */
class PlayerFacingCopyVoiceTest {

    /** 玩家可见文案里不许出现的第一人称。判据是词，不是「我」字——「你会看到」这类第二人称是正常的。 */
    private static final List<String> FIRST_PERSON = List.of("我们", "我方", "咱们", "本宿主");

    /** 表缩水到这个数以下，说明闸门扫的是空集合：「没扫到」会被误读成「没问题」。 */
    private static final int MIN_LABELS = 100;

    @Test
    void everyPlayerHintSpeaksInThirdPerson() {
        requireSomethingWasScanned(playerHints());
        requireThirdPerson(playerHints());
    }

    @Test
    void everyPlayerFixSpeaksInThirdPerson() {
        requireSomethingWasScanned(playerFixes());
        requireThirdPerson(playerFixes());
    }

    @Test
    void theCommittedCodeTableSpeaksInThirdPerson() throws Exception {
        Path table = Path.of(RefusalCodesExport.PATH);
        assertTrue(Files.isRegularFile(table), "缺少 " + RefusalCodesExport.PATH + "：机器可读码表不在，闸门扫不到玩家实际读到的那份文案");
        JsonNode entries = new ObjectMapper()
                .readTree(Files.readString(table, StandardCharsets.UTF_8))
                .path("entries");
        assertTrue(entries.isArray() && entries.size() >= MIN_LABELS, "码表条目数异常：" + entries.size());
        Map<String, String> hints = new LinkedHashMap<>();
        for (JsonNode entry : entries) {
            hints.put(entry.path("code").asText(), entry.path("zh_hint").asText());
        }
        requireThirdPerson(hints);
    }

    /** 反例①：四句第一人称必须被逐句点名，四个词一个都不许漏。 */
    @Test
    void aPlantedFirstPersonSentenceIsReported() {
        Map<String, String> planted = new LinkedHashMap<>();
        planted.put("PLANTED_WE", "我们解析不到目标；游戏可以继续，那条放宽不会生效。");
        planted.put("PLANTED_OUR_SIDE", "我方还在核算这条声明。");
        planted.put("PLANTED_US", "咱们先把这一条跳过。");
        planted.put("PLANTED_HOST", "本宿主暂时不处理这种注入端点。");

        Map<String, List<String>> found = firstPersonHits(planted);
        assertEquals(4, found.size(), "四句都带第一人称，闸门必须四句都点名，实际：" + found);
        assertTrue(found.get("PLANTED_WE").contains("我们"), "必须点名具体那个词：" + found);
        assertTrue(found.get("PLANTED_OUR_SIDE").contains("我方"), "必须点名具体那个词：" + found);
        assertTrue(found.get("PLANTED_US").contains("咱们"), "必须点名具体那个词：" + found);
        assertTrue(found.get("PLANTED_HOST").contains("本宿主"), "必须点名具体那个词：" + found);
    }

    /** 反例②：把塞进来的句子交给真正的断言，它必须红，并且报错里带上那个码。 */
    @Test
    void theGateItselfFailsOnAPlantedSentence() {
        AssertionError failure = assertThrows(
                AssertionError.class,
                () -> requireThirdPerson(Map.of("PLANTED_WE", "我们解析不到目标；游戏可以继续，那条放宽不会生效。")),
                "第一人称漏过去说明闸门只做了正例那一边");
        assertTrue(failure.getMessage().contains("PLANTED_WE"), "失败信息要点名是哪个码：" + failure.getMessage());
        assertTrue(failure.getMessage().contains("我们"), "失败信息要点名是哪个词：" + failure.getMessage());
    }

    /** 正例：第三方口吻的句子不许被误判（闸门只抓第一人称，不抓「模组」「加载器」这些合法主语）。 */
    @Test
    void thirdPersonSentencesPassTheGate() {
        Map<String, String> clean = new LinkedHashMap<>();
        clean.put("CLEAN_LOADER", "这个模组的一条访问转换规则，加载器解析不到目标；游戏可以继续，那条放宽不会生效。");
        clean.put("CLEAN_MOD", "这个模组没有加载器能读懂的描述文件，因此装不上；这是模组本身的问题，请向该模组作者报告。");
        clean.put("CLEAN_CONFLICT", "两个模组都想独占同一类功能的实现，两件互相冲突，无法同时加载；去掉其中一个再启动。");
        assertTrue(firstPersonHits(clean).isEmpty(), "第三方口吻被判成第一人称：" + firstPersonHits(clean));
        requireThirdPerson(clean);
    }

    private static Map<String, List<String>> firstPersonHits(Map<String, String> byCode) {
        Map<String, List<String>> offending = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : byCode.entrySet()) {
            List<String> words = new ArrayList<>();
            for (String word : FIRST_PERSON) {
                if (entry.getValue().contains(word)) {
                    words.add(word);
                }
            }
            if (!words.isEmpty()) {
                offending.put(entry.getKey(), words);
            }
        }
        return offending;
    }

    /**
     * 尺寸下限单列一条断言：它抓的是「表缩水或读空」，不是「有第一人称」。
     * 两者混在一条里，反例用例会以一个不相干的理由变红——闸门自己先假红，就没人信它的红。
     */
    private static void requireSomethingWasScanned(Map<String, String> byCode) {
        assertTrue(byCode.size() >= MIN_LABELS, "文案来源只有 " + byCode.size() + " 条，闸门扫不到东西等于没扫");
    }

    private static void requireThirdPerson(Map<String, String> byCode) {
        Map<String, List<String>> offending = firstPersonHits(byCode);
        assertTrue(offending.isEmpty(),
                "玩家可见文案里还有第一人称，主语只能是「加载器」「模组」「游戏」（码 → 命中的词）：" + offending);
    }

    private static Map<String, String> playerHints() {
        Map<String, String> hints = new LinkedHashMap<>();
        for (String code : CodeLabels.all()) {
            hints.put(code, CodeLabels.require(code).player());
        }
        return hints;
    }

    private static Map<String, String> playerFixes() {
        Map<String, String> fixes = new LinkedHashMap<>();
        for (String code : CodeLabels.all()) {
            fixes.put(code, CodeLabels.require(code).fix());
        }
        return fixes;
    }
}
