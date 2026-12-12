package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 搜索的判据与文案：按 id 与显示名匹配、命中数写成 {@code n/N}、自证行可被脚本按字段读。
 *
 * <h2>修的是什么</h2>
 *
 * <p>搜索框此前只是画出来的一行字：没有焦点、没有点击路径、匹配只看制品名，而且筛空之后列表上
 * 什么都不显示——玩家看到的是「点了没反应」和「列表突然空了」。这几条现在都是纯函数，
 * 不依赖屏幕对象也不用起游戏，所以能在用例里钉死。
 *
 * <h2>两条用例</h2>
 *
 * <ol>
 *   <li>正例：id 与显示名都参与匹配、大小写不敏感；命中数写成 {@code (1/15)}，零命中写成 {@code (0/15)}；</li>
 *   <li>反例：只匹配制品名的那条老判据必须<b>不成立</b>——用 id 才能找到的那一件，老判据说找不到。
 *       同时钉住玩家可见文案里没有第一人称（第三方口吻口径）。</li>
 * </ol>
 */
class ModsScreenSearchModelTest {

    private static final int TOTAL = 15;

    @Test
    void bothTheModIdAndTheDisplayNameMatchCaseInsensitively() {
        assertTrue(ModsScreen.matches("maid", "TouhouLittleMaid-1.20.1.jar", "touhou_little_maid"),
                "显示名（制品名）命中");
        assertTrue(ModsScreen.matches("LITTLE_MAID", "TouhouLittleMaid-1.20.1.jar", "touhou_little_maid"),
                "id 命中且不区分大小写");
        assertFalse(ModsScreen.matches("sodium", "TouhouLittleMaid-1.20.1.jar", "touhou_little_maid"),
                "两栏都不含这个串就不算命中");
        assertTrue(ModsScreen.matches("", "anything.jar", "any_mod"), "空串全命中");
    }

    @Test
    void matchingOnlyTheArtifactNameWouldMissTheModIdHit() {
        String query = "lithium";
        String artifact = "some-renamed-build-1.20.1.jar";
        String modId = "lithium";

        // 反例：修复前只按制品名匹配——这一条用例记的正是那个判据算不出来的形态。
        boolean artifactOnly = artifact.toLowerCase(java.util.Locale.ROOT).contains(query.toLowerCase(java.util.Locale.ROOT));
        assertFalse(artifactOnly, "前置事实：制品名里没有这个串（只按名字匹配必然漏掉）");
        assertTrue(ModsScreen.matches(query, artifact, modId), "按 id 与显示名两栏匹配才能找到它");
    }

    @Test
    void theCountsAreWrittenAsMatchesOverTotal() {
        assertEquals("Search… (type to filter)", ModsScreen.searchText(false, "", 0, TOTAL),
                "未输入时的提示语");
        assertEquals("Search: _", ModsScreen.searchText(true, "", 0, TOTAL), "编辑态要有可见光标");
        assertEquals("Search: maid_ (1/15)", ModsScreen.searchText(true, "maid", 1, TOTAL),
                "编辑态：光标 + 命中/总数");
        assertEquals("Search: zzz (0/15)", ModsScreen.searchText(false, "zzz", 0, TOTAL),
                "零命中也要写出 0/N，不许把列表清空后什么都不说");
        assertEquals(ModsScreen.emptyListText("zzz", 0, TOTAL), ModsScreen.emptyListText("zzz", 0, TOTAL),
                "同一输入同一文案");
        assertTrue(ModsScreen.emptyListText("zzz", 0, TOTAL).contains("0/15"),
                "筛空的列表上必须写着 0/N: " + ModsScreen.emptyListText("zzz", 0, TOTAL));
        assertTrue(ModsScreen.emptyListText("zzz", 0, TOTAL).contains("zzz"), "要点名筛的是哪个串");
        assertEquals("Nothing was loaded (see report)", ModsScreen.emptyListText("", 0, 0),
                "没有过滤串时才是「什么都没加载」");
    }

    @Test
    void theSearchLogLineCanBeReadFieldByField() {
        assertEquals("mods-screen search focus=true query=\"maid\" results=1",
                ModsScreen.searchLogLine(true, "maid", 1),
                "验收脚本按 focus/query/results 三个字段读这一行");
        assertEquals("mods-screen search focus=false query=\"\" results=15",
                ModsScreen.searchLogLine(false, "", 15));
    }

    @Test
    void filteredKeepsOrderAndDropsNonMatches() {
        List<LoadOutcomeModel.Row> rows = List.of(
                row("TouhouLittleMaid-1.20.1.jar", "touhou_little_maid"),
                row("create-1.20.1-6.0.8.jar", "create"),
                row("sodium-fabric-0.5.8.jar", "sodium"));

        assertEquals(List.of("TouhouLittleMaid-1.20.1.jar", "create-1.20.1-6.0.8.jar", "sodium-fabric-0.5.8.jar"),
                ModsScreen.filtered(rows, "").stream().map(LoadOutcomeModel.Row::artifact).toList(),
                "空串原样返回，顺序不变");
        assertEquals(List.of("create-1.20.1-6.0.8.jar"),
                ModsScreen.filtered(rows, "CREATE").stream().map(LoadOutcomeModel.Row::artifact).toList(),
                "命中一件时只剩它，且大小写不敏感");
        assertEquals(List.of(), ModsScreen.filtered(rows, "zzz").stream().toList(), "零命中就是空表");
    }

    @Test
    void playerFacingCopyUsesThirdPerson() {
        String capabilities = ModsScreen.CAPABILITIES_LINE;
        assertEquals("Capabilities the loader could not apply: ", capabilities,
                "与 UNIM-132 在 #370 里定下的那句一致，不另发明说法");
        for (String text : List.of(capabilities, "Nothing was loaded (see report)",
                "Search… (type to filter)", "No mods match \"x\" (0/3)")) {
            String lower = text.toLowerCase(java.util.Locale.ROOT);
            assertFalse(lower.matches(".*\\bwe\\b.*") || lower.contains("our "),
                    "玩家可见文案不许用第一人称: " + text);
            assertFalse(text.contains("我们") || text.contains("我方"),
                    "玩家可见文案不许用第一人称: " + text);
        }
    }

    private static LoadOutcomeModel.Row row(String artifact, String modId) {
        return new LoadOutcomeModel.Row(
                artifact, "FABRIC", "FULLY_EFFECTIVE", List.of(),
                LoadReport.Identity.of(modId, "1.0.0", List.of()));
    }
}
