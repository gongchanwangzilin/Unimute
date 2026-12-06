package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.ClientBrand;
import org.junit.jupiter.api.Test;

/**
 * 主菜单左下角那行身份的字：{@code Unimute <版本> | <N> mods}。
 *
 * <p>两个方向都要钉：
 *
 * <ul>
 *   <li>件数拿得到：这一行必须同时带名字、版本与件数，玩家一眼能看出「装了几件」；</li>
 *   <li>件数拿不到：**只印名字与版本**，绝不写一个 0 或 {}——「拿不到」与「零件」在屏幕上必须是两个样子，
 *       否则玩家会以为模组一个都没加载上。</li>
 * </ul>
 *
 * <p>还有一条是编码约束：这一行早期就上屏，中文在这里是永久方块，所以只许 ASCII。
 */
class TitleFooterTextTest {

    @Test
    void carriesLoaderNameVersionAndModCount() {
        String text = TitleFooter.text(6);
        assertEquals("Unimute " + ClientBrand.loaderVersion() + " | 6 mods", text,
                "名字 + 版本 + 件数三样都要在，件数取自本次加载");
        assertTrue(text.contains(ClientBrand.loaderVersion()), "版本必须是构造期那一串，不是另写一份");
    }

    @Test
    void withoutACountPrintsIdentityOnlyAndNeverInventsZero() {
        String text = TitleFooter.text(-1);
        assertEquals("Unimute " + ClientBrand.loaderVersion(), text, "拿不到件数就只印名字与版本");
        assertFalse(text.contains("0 mods"), "不许把「拿不到」写成「零件」");
        assertFalse(text.contains("mods"), "连量词都不出现，读的人才不会把它当成一个数");
    }

    @Test
    void staysAsciiBecauseTheFontMayNotBeLoaded() {
        for (int mods : new int[] {-1, 0, 1, 437}) {
            String text = TitleFooter.text(mods);
            assertTrue(text.chars().allMatch(value -> value < 0x80),
                    "早期屏幕上的字只许 ASCII，否则是永久方块: " + text);
        }
    }
}
