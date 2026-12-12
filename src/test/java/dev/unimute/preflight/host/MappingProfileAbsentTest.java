package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.CodeLabels;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.Refusals;
import dev.unimute.host.LoaderPipeline;
import org.junit.jupiter.api.Test;

/**
 * 装配点取档的正反两面：缺档必须带码拒绝，现有档案必须照旧放行。
 *
 * <p>为什么需要这一组：{@code forVersion} 返回空本身是诚实的，但它的调用方如果把空当成「就用默认那一版」，
 * 症状是一整套命名空间套在另一版符号上——日志里看不出是猜的，玩家的报错全指向模组。
 * 所以装配路径改走 {@code requireForVersion}，缺档抛带码的拒绝；这两条用例就是那条路的守卫。
 */
class MappingProfileAbsentTest {

    /** 正向：请求一个没有档案的版本 → 带码拒绝，detail 说清「要哪一版、现有哪几版」。 */
    @Test
    void requestingAVersionWithoutAProfileIsRefusedWithItsOwnCode() {
        MappingProfile.MissingProfile missing = assertThrows(
                MappingProfile.MissingProfile.class, () -> MappingProfile.requireForVersion("1.21.1"));

        LoadRefusal refusal = missing.refusal();
        assertEquals(Refusals.MAPPING_PROFILE_ABSENT, refusal.code());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "档案是我们的数据，缺了是我们的债，不是模组坏");
        assertEquals("CLS-028", refusal.clause());
        String detail = refusal.detail();
        assertTrue(detail.contains("1.21.1"), "detail 必须说清我们要的是哪一版，实际: " + detail);
        assertTrue(detail.contains("1.20.1"), "detail 必须列出我们现有的档案，实际: " + detail);
    }

    /** 新码必须有玩家可读文案，否则拒绝行对玩家只剩一个码。 */
    @Test
    void theNewCodeHasAPlayerFacingLabel() {
        assertEquals(
                CodeLabels.Owner.LOADER_DEFECT,
                CodeLabels.require(Refusals.MAPPING_PROFILE_ABSENT).owner());
        assertTrue(
                CodeLabels.require(Refusals.MAPPING_PROFILE_ABSENT).player().contains("档案"),
                "玩家文案必须说清是载体侧缺档案，实际: "
                        + CodeLabels.require(Refusals.MAPPING_PROFILE_ABSENT).player());
    }

    /** 反向：现有档案必须照旧取到，且装配点用的就是这一份（不是另取一次）。 */
    @Test
    void theExistingProfileStillResolvesOnTheDefaultPath() {
        MappingProfile profile = MappingProfile.requireForVersion("1.20.1");
        assertEquals("1.20.1", profile.minecraftVersion());
        assertEquals(MappingProfile.RuntimeRemap.REQUIRED, profile.runtimeRemap());
        assertEquals(
                MappingProfile.ClientMappings.PRESENT,
                profile.clientMappings(),
                "1.20.1 是有客户端映射表的版本，这一格不许被「缺档」的改动带偏");

        assertEquals(
                profile,
                new LoaderPipeline().profile(),
                "装配点的档案必须走 requireForVersion 解析出来的那一份");
    }

    /** 查不到就是查不到：可选入口不许偷偷回退到 1.20.1。 */
    @Test
    void theOptionalAccessorDoesNotFallBackToTheDefaultVersion() {
        assertTrue(MappingProfile.forVersion("1.21.1").isEmpty());
        assertInstanceOf(
                MappingProfile.class,
                MappingProfile.forVersion("1.20.1").orElseThrow());
    }
}
