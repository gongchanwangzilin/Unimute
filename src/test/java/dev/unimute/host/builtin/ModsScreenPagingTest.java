package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * 翻页算术：**首行下标**的去向，纯函数，钉死。
 *
 * <p>为什么这条值得单列：实测那次 `scroll line=0/0` 连出两条——跳节之后按 PageDown 视图没动。
 * 真因是自测动作在排版结果落地之前跑，总行数读到 0，于是任何翻页都被夹回 0。
 * 而「首行 / 总行数」这两个数当时也没写清各自是什么，读日志的人只能猜。
 * 所以这里把语义写进用例：第一个数永远是首行下标，段尾停在「最后一页的首行」。
 */
class ModsScreenPagingTest {

    private static final int PAGE_UP = 266;
    private static final int PAGE_DOWN = 267;
    private static final int HOME = 268;
    private static final int END = 269;

    /** 实测形态：1433 行、一屏 12 行。 */
    @Test
    void pageDownFromASectionStartMovesByOnePage() {
        int next = ModsScreen.scrollFor(PAGE_DOWN, 13, 12, 1433);
        assertEquals(24, next, "PageDown 从第 13 行起应前进 一页-1 = 11 行");
    }

    @Test
    void endGoesToTheLastPagesFirstLine() {
        assertEquals(1421, ModsScreen.scrollFor(END, 13, 12, 1433), "End 停在最后一页的首行，不是最后一行");
    }

    @Test
    void pageDownNeverPassesTheLastPage() {
        assertEquals(1421, ModsScreen.scrollFor(PAGE_DOWN, 1421, 12, 1433));
        assertEquals(1421, ModsScreen.scrollFor(PAGE_DOWN, 1420, 12, 1433), "越过末页要夹回末页首行");
    }

    @Test
    void pageUpAndHomeGoBackwardsAndStopAtZero() {
        assertEquals(13, ModsScreen.scrollFor(PAGE_UP, 24, 12, 1433));
        assertEquals(0, ModsScreen.scrollFor(PAGE_UP, 5, 12, 1433), "倒退不许小于 0");
        assertEquals(0, ModsScreen.scrollFor(HOME, 900, 12, 1433));
    }

    /** 空输入那条判据：没有内容时翻页不该把位置算成负数或越界。 */
    @Test
    void anEmptyDetailHasOnlyPageZero() {
        assertEquals(0, ModsScreen.lastPage(0, 12));
        assertEquals(0, ModsScreen.scrollFor(PAGE_DOWN, 0, 12, 0));
        assertEquals(0, ModsScreen.scrollFor(END, 0, 12, 0));
    }

    @Test
    void contentShorterThanOneScreenStillSitsOnPageZero() {
        assertEquals(0, ModsScreen.lastPage(5, 12));
        assertEquals(0, ModsScreen.scrollFor(PAGE_DOWN, 0, 12, 5));
    }

    @Test
    void keysWeDoNotHandleSaySo() {
        assertEquals(-1, ModsScreen.scrollFor(65, 10, 12, 1433), "不认识的键要返回 -1，由调用方交回原版");
    }
}
