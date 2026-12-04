package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 两个跳过计数必须分开：**计划级**是「可选目标不在」，**注入点级**是「目标在但注入点没找到」。
 *
 * <p>缺陷形态（实测踩到）：判决行的 {@code skipped=} 只取静态计划的可选跳过，注入台账里的 SKIPPED 行一条都不进。
 * 一个制品有 5 处 {@code @At} 零匹配、我们一处都没注入，判决行仍印 {@code skipped=0}——启动摘要里
 * 「本次放弃了什么」整整少了一类，而玩家看不出自己少了功能。
 *
 * <p>两条用例唯一变量就是「哪一栏有数」：合成一个数时这两条不可能同时通过。
 */
class RefusalTallySkipSplitTest {

    @Test
    void planLevelSkipsDoNotBleedIntoTheInjectionPointCount() {
        RefusalTally tally = RefusalTally.of(List.of(), 3, 0);

        assertEquals(3, tally.planSkipped(), "计划级跳过必须记在它自己那一栏");
        assertEquals(0, tally.injectionPointSkipped(), "计划级跳过不许被算成注入点级");
        assertEquals(0, tally.total(), "跳过不是拒绝记录，不进任何桶");
    }

    @Test
    void injectionPointSkipsDoNotBleedIntoThePlanLevelCount() {
        RefusalTally tally = RefusalTally.of(List.of(), 0, 5);

        assertEquals(0, tally.planSkipped(), "注入点级跳过不许被算成计划级");
        assertEquals(5, tally.injectionPointSkipped(), "注入点级跳过必须记在它自己那一栏");
        assertEquals(0, tally.total(), "跳过不是拒绝记录，不进任何桶");
    }

    @Test
    void bothSidesDefaultToZero() {
        RefusalTally tally = RefusalTally.of(List.of());

        assertEquals(0, tally.planSkipped(), "没有跳过时必须自己说 0，而不是省略这一栏");
        assertEquals(0, tally.injectionPointSkipped(), "没有跳过时必须自己说 0，而不是省略这一栏");
    }

    @Test
    void negativeCountsAreRejectedOnEitherSide() {
        assertThrows(IllegalArgumentException.class, () -> RefusalTally.of(List.of(), -1, 0));
        assertThrows(IllegalArgumentException.class, () -> RefusalTally.of(List.of(), 0, -1));
    }
}
