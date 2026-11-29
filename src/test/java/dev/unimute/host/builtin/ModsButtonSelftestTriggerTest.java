package dev.unimute.host.builtin;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 自测开关的触发判定：**两个方向都要钉住**。
 *
 * <p>开关现在的形态是「模式,动作,动作…」：{@code mods} 触发，{@code mods,jump:2,page:down,end} 也必须触发；
 * 而 {@code modsfx}、{@code modsfoo,jump:2} 不许触发——用 {@code startsWith("mods")} 就会把后者一起放进来，
 * 等于给以后留一个「为什么它自己开了」的谜。
 *
 * <p>只钉「该触发」那一条是不够的：那种判据在写成 {@code startsWith} 时同样是绿的。
 */
class ModsButtonSelftestTriggerTest {

    @AfterEach
    void clearProperty() {
        System.clearProperty(ModsButton.SELFTEST_PROPERTY);
    }

    @Test
    void plainModsTriggers() {
        System.setProperty(ModsButton.SELFTEST_PROPERTY, "mods");
        assertTrue(ModsButton.selftestRequested());
    }

    @Test
    void modsWithAnActionSequenceTriggers() {
        System.setProperty(ModsButton.SELFTEST_PROPERTY, "mods,jump:2,page:down,end");
        assertTrue(ModsButton.selftestRequested(), "带动作序列的开关必须同样触发，否则自测口永远按不下去");
    }

    @Test
    void aLookalikeModeDoesNotTrigger() {
        System.setProperty(ModsButton.SELFTEST_PROPERTY, "modsfx");
        assertFalse(ModsButton.selftestRequested(), "modsfx 不是 mods，不许按 startsWith 放进来");
    }

    @Test
    void aLookalikeModeWithActionsDoesNotTrigger() {
        System.setProperty(ModsButton.SELFTEST_PROPERTY, "modsfoo,jump:2");
        assertFalse(ModsButton.selftestRequested(), "逗号前第一段不是 mods 就不触发");
    }

    @Test
    void absentPropertyDoesNotTrigger() {
        assertFalse(ModsButton.selftestRequested(), "没设开关时行为必须一字不变");
    }
}
