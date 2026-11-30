package dev.unimute.boot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 主菜单左下角那行版本串：必须是我们的名字，不许出现 Forge / Fabric / 原版串。
 *
 * <p>版本串由引导层生成：启动器版本来自 json 的 {@code -Dminecraft.launcher.version}，
 * 括注里的原版版本来自 {@code --version} 实参——两处都是命令行事实，不是写死的字面量。
 */
class BootVersionStringTest {

    @Test
    void versionStringIsOursAndCarriesTheVanillaVersionInParentheses() {
        String previous = System.getProperty("minecraft.launcher.version");
        try {
            System.setProperty("minecraft.launcher.version", "0.1.0-round13");
            String text = UnimuteEntry.versionString(new String[] {
                    "--username", "Player", "--version", "1.20.1", "--gameDir", "run"});
            // 构建戳跟在括号后面（` · 55a81f89`），来源与这里读的是同一个：
            // `e92ab4c93` 把戳加进窗口标题与首行日志，而这条断言停在加戳之前的形态，
            // 所以它比代码旧一个版本——改成「恰好是基础串 + 那个后缀」，不多不少。
            assertEquals("Unimute 0.1.0-round13 (1.20.1)" + BuildStamp.titleSuffix(), text);
            assertTrue(text.startsWith("Unimute 0.1.0-round13 (1.20.1) "),
                    "基础串没变，变的只该是尾部那一截构建戳：" + text);
        } finally {
            if (previous == null) {
                System.clearProperty("minecraft.launcher.version");
            } else {
                System.setProperty("minecraft.launcher.version", previous);
            }
        }
    }
}
