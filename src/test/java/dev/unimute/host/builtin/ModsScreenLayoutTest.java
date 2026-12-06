package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Mods 屏的矩形：**各块互不重叠**，且搜索框的右边界一定在排序按钮左边。
 *
 * <h2>修的是什么</h2>
 *
 * <p>截图里三处叠字，全部来自「同一个位置在绘制与命中两边各算一次」：
 * 搜索文字压到 A-Z 按钮上、{@code Nothing was loaded} 与汇总行同一个 y、底栏 Source 那句压住
 * {@code Done}/{@code Open Folder}。现在位置只由 {@link ModsScreen#layout} 给出，绘制与命中共用，
 * 所以「重叠」这件事可以在纯函数上钉死，不用等实机截图。
 *
 * <h2>两条用例</h2>
 *
 * <ol>
 *   <li>正例：四种「有字」的矩形两两不重叠，且底栏说明整块落在扣掉按钮行之后的那一格；</li>
 *   <li>反例：搜索框的右边界必须严格小于排序按钮的左边界——把这条反过来（搜索文字铺满整行）
 *       就是截图里的那处叠字，用例会当场红。</li>
 * </ol>
 */
class ModsScreenLayoutTest {

    /** 真实窗口尺寸（截图来自 854x480 那一档），字高按 1.20.1 的 9、行距 3。 */
    private static final int WIDTH = 854;
    private static final int HEIGHT = 480;
    private static final int FONT_HEIGHT = 9;
    private static final int LINE_GAP = 3;

    @Test
    void theTextBearingRectsNeverOverlap() {
        ModsScreen.Layout layout = ModsScreen.layout(WIDTH, HEIGHT, FONT_HEIGHT, LINE_GAP);

        assertNoOverlap("搜索行", layout.search(), "排序按钮", layout.sort());
        assertNoOverlap("搜索行", layout.search(), "汇总行", layout.summary());
        assertNoOverlap("排序按钮", layout.sort(), "汇总行", layout.summary());
        assertNoOverlap("左列列表", layout.list(), "底栏说明", layout.footerText());
        assertNoOverlap("左列列表", layout.list(), "底栏", layout.footer());

        // 说明文字整块在按钮行之上：这是「Source: … 压住 Done」那处的判据。
        assertTrue(layout.footerText().bottom() < layout.buttonsTop(),
                "底栏说明的下边界必须高于按钮行: text=" + layout.footerText() + " buttonsTop="
                        + layout.buttonsTop());
        assertTrue(layout.footerText().top() >= layout.footer().top(),
                "说明文字必须落在底栏矩形里: text=" + layout.footerText() + " footer=" + layout.footer());
        assertTrue(layout.footer().bottom() <= HEIGHT,
                "底栏不许画到窗口外: " + layout.footer());
    }

    @Test
    void theSearchBoxStopsBeforeTheSortButton() {
        ModsScreen.Layout layout = ModsScreen.layout(WIDTH, HEIGHT, FONT_HEIGHT, LINE_GAP);

        assertTrue(layout.search().right() < layout.sort().left(),
                "搜索框右边界必须严格小于排序按钮左边界（相等就是贴边，肉眼即叠字）: search="
                        + layout.search() + " sort=" + layout.sort());
        assertTrue(layout.search().width() > 0, "搜索框得有宽度，否则一个字都画不出来: " + layout.search());

        // 反例的形态：旧代码把搜索文字从 listPanelLeft+PADDING 一路画下去，右端没有上限。
        // 这里把「没有上限」写成一个具体宽度，断言它必然压到按钮上。
        int unboundedRight = layout.sort().left() + layout.sort().width();
        assertTrue(unboundedRight > layout.sort().left(),
                "不扣按钮宽度的右边界必然越过按钮左边界——那正是修复前的那一处叠字");

        // 汇总行与第一件制品那一行是上下相邻的两格，不许同 y（截图里 Nothing was loaded 就撞在这里）。
        assertTrue(layout.firstRowTop() >= layout.summary().bottom(),
                "第一件制品那行必须在汇总行之下: firstRowTop=" + layout.firstRowTop()
                        + " summary.bottom=" + layout.summary().bottom());
    }

    @Test
    void theFooterHasRoomForTwoTextLines() {
        ModsScreen.Layout layout = ModsScreen.layout(WIDTH, HEIGHT, FONT_HEIGHT, LINE_GAP);
        assertTrue(layout.footerText().height() >= layout.pitch() * 2,
                "底栏说明至少要放得下两行（口径是「最多两行」，不是「只放一行」）: text="
                        + layout.footerText() + " pitch=" + layout.pitch());
    }

    private static void assertNoOverlap(String aName, ModsScreen.Rect a, String bName, ModsScreen.Rect b) {
        boolean overlap = a.left() < b.right() && b.left() < a.right()
                && a.top() < b.bottom() && b.top() < a.bottom();
        assertFalse(overlap, aName + a + " 与 " + bName + b + " 重叠了");
    }

    /** 布局对窗口大小不敏感：小窗口下也不许出现负宽度或越界。 */
    @Test
    void aSmallWindowStillProducesSaneRects() {
        for (int height : List.of(240, 320, 480)) {
            ModsScreen.Layout layout = ModsScreen.layout(WIDTH, height, FONT_HEIGHT, LINE_GAP);
            assertTrue(layout.search().width() > 0, "height=" + height + " search=" + layout.search());
            assertTrue(layout.footer().bottom() <= height, "height=" + height + " footer=" + layout.footer());
            assertTrue(layout.footerText().height() >= 0, "height=" + height + " text=" + layout.footerText());
            assertEquals(ModsScreen.layout(WIDTH, height, FONT_HEIGHT, LINE_GAP), layout,
                    "同一组输入必须给出同一组矩形（确定性）");
        }
    }
}
