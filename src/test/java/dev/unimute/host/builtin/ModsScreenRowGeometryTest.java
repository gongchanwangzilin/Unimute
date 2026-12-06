package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 列表行的几何只有一个出处：给定行号返回它的 y，给定鼠标 y 返回行号，两者严格互逆。
 *
 * <h2>修的是什么</h2>
 *
 * <p>绘制用 {@code top + (index - listOffset + 1) * ROW_HEIGHT}，悬停提示却直接用
 * {@code (mouseY - top) / ROW_HEIGHT} 去索引 {@code rowLabels[]}：既没有 {@code - 1}（摘要那一行），
 * 也没有补 {@code listOffset}（滚动偏移）。后果不是「差一行」这种抽象错误——
 * <b>悬停显示的是别的模组的名字</b>，而且滚得越多偏得越远。
 *
 * <h2>两条用例</h2>
 *
 * <ol>
 *   <li>正例：任意滚动偏移下，{@code rowIndexAt(centerOf(row(i))) == i}；</li>
 *   <li>反例：旧写法（不补偏移的那次除法）在同一个点上算出别的行号——它正是「悬停显示错名字」的成因，
 *       同时摘要行与窗口外的行必须落 {@code -1}（「没落在任何一行上」是一个明确的值，不是第 0 行）。</li>
 * </ol>
 */
class ModsScreenRowGeometryTest {

    /** 列表的起点（真实值由字体高度算出，这里取一个固定值即可——几何与它无关，只要求同一份输入）。 */
    private static final int TOP = 24;

    /** 一屏画多少行：取一个小于总数的小窗口，这样「窗口外」这一档也能测到。 */
    private static final int VISIBLE = 8;

    @Test
    void hitTestIsTheInverseOfRowPlacementForEveryScrollOffset() {
        int rowHeight = ModsScreen.rowTop(TOP, 0, 1) - ModsScreen.rowTop(TOP, 0, 0);
        assertTrue(rowHeight > 0, "行高必须为正: " + rowHeight);
        for (int offset : new int[] {0, 1, 5, 37}) {
            for (int index = offset; index < offset + VISIBLE; index++) {
                int center = ModsScreen.rowTop(TOP, offset, index) + rowHeight / 2;
                assertEquals(
                        index,
                        ModsScreen.rowIndexAt(TOP, offset, VISIBLE, center),
                        "偏移 " + offset + " 下第 " + index + " 行的中心必须命中它自己（y=" + center + "）");
            }
        }
    }

    @Test
    void theOldFormulaWithoutScrollOffsetLandsOnADifferentRow() {
        int offset = 10;
        int index = 12;
        int rowHeight = ModsScreen.rowTop(TOP, 0, 1) - ModsScreen.rowTop(TOP, 0, 0);
        int center = ModsScreen.rowTop(TOP, offset, index) + rowHeight / 2;

        assertEquals(index, ModsScreen.rowIndexAt(TOP, offset, VISIBLE, center), "修后的命中是它自己");
        int oldFormula = (center - TOP) / rowHeight;
        assertNotEquals(
                index,
                oldFormula,
                "旧写法（既没减摘要行、也没补滚动偏移）在同一 y 上算出 " + oldFormula
                        + "，与真实行 " + index + " 不同——悬停显示别的模组的名字就是这么来的");

        assertEquals(-1, ModsScreen.rowIndexAt(TOP, 0, VISIBLE, TOP + rowHeight / 2),
                "摘要那一行不是制品行：命中必须是 -1，不是第 0 件");
        assertEquals(-1, ModsScreen.rowIndexAt(TOP, 0, VISIBLE, ModsScreen.rowTop(TOP, 0, VISIBLE) + rowHeight / 2),
                "窗口外（第 VISIBLE 行）不许被命中——不可见的行不该有悬停");
    }
}
