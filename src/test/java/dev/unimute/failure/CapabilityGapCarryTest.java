package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 缺口要能表达「做了一部分」。
 *
 * <p>用户定的三种合法结局是：做了／不能做／做了一部分并说明。缺口模型只有「有缺口／无缺口」时，
 * 第三类结果在报表里根本不存在——「16 项声明承载了 1 项」会被显示成和「一条都没做」一样。
 */
class CapabilityGapCarryTest {

    private static final String CODE = "MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED";

    @Test
    void partiallyCarriedGapSaysHowMuchItCarried() {
        CapabilityGap gap = CapabilityGap.partial(
                CODE, "selector 16 项", "com.example.Mixin#a@Inject", "正则选择器只承载了其中首项", 16, 1);

        assertTrue(gap.partiallyCarried(), "承载了 1 项就是部分承载，不许与「一条都没做」并列");
        assertEquals("16 项声明中承载了 1 项", gap.carryReport());
        assertEquals(16, gap.carry().declared());
        assertEquals(1, gap.carry().carried());
    }

    @Test
    void unchangedGapMeansNothingWasCarried() {
        CapabilityGap gap = new CapabilityGap(CODE, "decl", "loc", "这条声明我们没做到");

        assertFalse(gap.partiallyCarried());
        assertEquals(0, gap.carry().carried());
        assertEquals(1, gap.carry().declared());
    }

    @Test
    void fullyCarriedIsNotAGapAtAll() {
        assertThrows(
                IllegalArgumentException.class,
                () -> CapabilityGap.Carry.partial(4, 4),
                "全部承载不是缺口：进缺口台账会让「零缺口」这个目标永远达不到");
    }

    @Test
    void countsMustBeConsistent() {
        assertThrows(IllegalArgumentException.class, () -> CapabilityGap.Carry.none(0), "缺一项都算不得缺口");
        assertThrows(IllegalArgumentException.class, () -> new CapabilityGap.Carry(3, 4), "承载数不能超过声明项数");
        assertThrows(IllegalArgumentException.class, () -> new CapabilityGap.Carry(3, -1), "承载数不能为负");
    }

    @Test
    void carryDoesNotChangePerCodeCounting() {
        List<CapabilityGap> gaps = List.of(
                CapabilityGap.partial(CODE, "a", "loc-a", "正则选择器只承载了其中首项", 16, 1),
                new CapabilityGap(CODE, "b", "loc-b", "这条声明我们没做到"));

        assertEquals(2, CapabilityGap.countByCode(gaps).get(CODE), "部分承载仍是一条缺口，按码计数不受影响");
    }
}
