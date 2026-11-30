package dev.unimute.boot.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 窗口标题只由一处产出。
 *
 * <p>事故形态（2026-11-29 用户截图）：标题栏显示 {@code Unimute Unimute 0.1.0-round13 (1.20.1)}。
 * 成因不是拼错，而是**同一个事实两个产出方**——`SplashText` 给了 "Unimute"，而 `version` 本身
 * 已经是 `Unimute <launcherVersion> (<mcVersion>)`，两处一拼就重复。
 *
 * <p>所以这条用例钉的不是「拼出来的串对不对」，而是「品牌名从头到尾只出现一次」——
 * 谁哪天又在标题上加前缀，这条会立刻红。
 */
class WindowTitleBrandOnceTest {

    private static final String BRAND = "Unimute 0.1.0-round13 (1.20.1)";

    @Test
    void brandAppearsExactlyOnceInTheWindowTitle() {
        String title = BootProgress.windowTitle(BRAND);
        assertEquals(BRAND, title, "标题必须就是品牌串本身，不加前缀也不加后缀");
        assertEquals(
                1,
                occurrences(title, "Unimute"),
                "品牌名在标题里只许出现一次，实际标题: " + title);
    }

    @Test
    void aVersionOnlyInputStillYieldsOneBrand() {
        // 有人把不含品牌的版本串传进来时，标题里也不该凭空多出第二个品牌名。
        String title = BootProgress.windowTitle("1.20.1");
        assertEquals(0, occurrences(title, "Unimute"), "标题产出方不加前缀，实际: " + title);
        assertTrue(title.contains("1.20.1"), "版本号要在标题里: " + title);
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int index = text.indexOf(needle);
        while (index >= 0) {
            count++;
            index = text.indexOf(needle, index + needle.length());
        }
        return count;
    }
}
