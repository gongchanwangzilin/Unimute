package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Rectangle;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 启动界面的版面：<b>每一行各占一行，谁也不许压着谁</b>。
 *
 * <p>这是实测踩出来的：统计行钉在 {@code y=162}、模组第一行从 {@code y=164} 开始，用户看到的是
 * 「已确认」和第一件模组的名字糊成一团。当时没有任何东西会红——因为版面是散落在摆位代码里的魔法数。
 * 所以版面提成 {@link BootProgress#rows()}：摆放和这条用例共用同一份坐标。
 */
class SplashLayoutTest {

    @Test
    void rowsNeverOverlapAndStayInsideTheContentWidth() {
        List<Rectangle> rows = BootProgress.rows();
        // 3 行抬头（标题 / 阶段 / 模组汇总）+ 6 行模组 + 4 行尾（状态 / 统计 / 说明抬头 / 说明正文）。
        // 尾行从 2 变 4 是因为说明那两行也进了 rows()。这个数仍然是 rows() 的性质：等 BootProgress
        // 把 MOD_ROWS 与 TAIL_ROWS 放开到包内可见，这里改成相加那两个常量，不再出现字面量。
        assertEquals(3 + 6 + 4, rows.size(), "标题/阶段/模组汇总 + 六行模组 + 状态/统计/说明两行: " + rows);
        for (int index = 0; index < rows.size(); index++) {
            Rectangle row = rows.get(index);
            assertTrue(row.height > 0, "第 " + index + " 行高度必须为正: " + row);
            assertTrue(row.x >= 0 && row.x + row.width <= 560, "第 " + index + " 行越出窗口宽度: " + row);
            if (index == 0) {
                continue;
            }
            Rectangle previous = rows.get(index - 1);
            int previousBottom = previous.y + previous.height;
            assertTrue(row.y >= previousBottom,
                    "第 " + index + " 行压在上一行上（上一行底边 " + previousBottom + "，本行顶边 " + row.y + "）");
        }
    }

    @Test
    void progressBarSitsBelowEveryRow() {
        List<Rectangle> rows = BootProgress.rows();
        Rectangle last = rows.get(rows.size() - 1);
        assertTrue(last.y + last.height < 300,
                "最后一行必须在进度条之上（进度条按窗口底部定位，窗口高度由这一行的底边算出）: " + last);
    }
}
