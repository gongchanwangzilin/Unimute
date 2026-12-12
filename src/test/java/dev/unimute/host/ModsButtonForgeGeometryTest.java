package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.unimute.host.builtin.ModsButton;
import org.junit.jupiter.api.Test;

/**
 * 主菜单「Mods」按钮的几何：与 Forge 47.4.28 同源同值，并且**永远不是一根竖条**。
 *
 * <p>这四个数不是调出来的，是从 Forge 的字节码里读出来的：
 * {@code forge-1.20.1-47.4.28-client.jar} 的 {@code net/minecraft/client/gui/screens/TitleScreen#m_7856_}：
 *
 * <pre>
 *   k = this.height / 4 + 48
 *   Forge  Mods  : pos(this.width / 2 - 100, k + 48).size(98, 20)
 *   vanilla Realms: dimensions(this.width / 2 + 2, k + 48, 98, 20)
 * </pre>
 *
 * <p>钉两个方向：① 数值与 Forge 一致；② 高度恒为 20、宽度恒为 98——真实事故是按钮被算成
 * 56×156 的一根竖条压在中列按钮上，而当时的日志看起来完全正常（回读行把 width/height 打成了 x/y）。
 */
class ModsButtonForgeGeometryTest {

    @Test
    void matchesForgeTitleScreenRowSlot() {
        ModsButton.Geometry geometry = ModsButton.geometryFor(427, 240);
        assertEquals(113, geometry.x(), "x = width/2 - 100（Forge: pos(this.width / 2 - 100, k + 48)）");
        assertEquals(156, geometry.y(), "y = height/4 + 96（= k+48，Forge 的 pos(width/2-100, k+48)）；"
                + "该行右半格为空，Options/Quit 在 k+84，所以它本来就独占一行");
        assertEquals(98, geometry.width(), "与同屏 Options/Quit、Realms 同宽");
        assertEquals(20, geometry.height(), "原版按钮高");
    }

    @Test
    void sitsInTheLeftSlotOfTheRowVanillaRealmsOccupies() {
        int screenWidth = 854;
        int screenHeight = 480;
        ModsButton.Geometry geometry = ModsButton.geometryFor(screenWidth, screenHeight);
        int k = screenHeight / 4 + 48;
        assertEquals(k + 48, geometry.y(), "y = k+48：这一行右半格是空的（Multiplayer/Realms 在 k+24、Options/Quit 在 k+84）");
        assertEquals(screenWidth / 2 - 100, geometry.x(), "左半格从 width/2-100 起");
        int realmsX = screenWidth / 2 + 2;
        assertEquals(realmsX - (geometry.x() + geometry.width()), 4, "与 Realms 左边界仍留 4 像素");
        assertNotEquals(geometry.y(), k + 24, "不许落在 Multiplayer/Realms 那一行：矩形与 Multiplayer 完全重合"
                + "（同 x、同宽、同高），两条文案同格渲染——实机 dist fa944af0 的截图就是这一形态");
    }

    @Test
    void heightStaysTwentyOnEveryScreenSizeSoItCanNeverBecomeAVerticalBar() {
        for (int height : new int[] {120, 180, 240, 360, 480, 1080}) {
            ModsButton.Geometry geometry = ModsButton.geometryFor(640, height);
            assertEquals(20, geometry.height(), "屏高 " + height + " 时高度仍是 20");
            assertEquals(98, geometry.width(), "屏高 " + height + " 时宽度仍是 98（宽高不许互换）");
        }
    }

    @Test
    void refusesNonPositiveScreenSizeInsteadOfProducingGeometryOffscreen() {
        assertThrows(IllegalArgumentException.class, () -> ModsButton.geometryFor(0, 240));
        assertThrows(IllegalArgumentException.class, () -> ModsButton.geometryFor(427, 0));
        assertThrows(IllegalArgumentException.class, () -> ModsButton.geometryFor(-1, -1));
    }
}
