package dev.unimute.preflight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.IrFixtures;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 可选 Mixin 被跳过时必须在台账上留一行：带码、带理由、带覆盖度证据。
 *
 * <p>此前这条路径只往 {@code Plan.optionalInapplicable} 里塞一个记录，报告侧不认它，于是
 * {@code pipeline.unmappedDebts()} 是空的、日志里一个字都没有——玩家少一次注入，谁都不知道。
 * 「静默少做不合法」在这里的含义是：跳过可以，但必须说清跳过的是什么、为什么、证据在哪。
 */
class OptionalMixinSkipLedgerTest {

    private static final String TARGET = "net.minecraft.entity.LivingEntity#jump()V";

    private static MixinPreflight.Result run(boolean required) {
        UmIr.Mod mod = IrFixtures.mod(
                "examplemod",
                List.of(IrFixtures.target("net.minecraft.entity.LivingEntity", "jump()V",
                        UmIr.InjectionStrategy.INJECT)),
                required);
        return new MixinPreflight().check(List.of(mod), IrFixtures.registryContaining(Set.of()));
    }

    @Test
    void skippedOptionalConfigCarriesItsOwnCodeAndReason() {
        MixinPreflight.Result.Accepted accepted = assertInstanceOf(MixinPreflight.Result.Accepted.class, run(false));

        assertEquals(1, accepted.plan().optionalInapplicable().size());
        MixinPreflight.OptionalMixinInapplicable skipped = accepted.plan().optionalInapplicable().get(0);
        assertEquals(dev.unimute.failure.LedgerCodes.SKIPPED_OPTIONAL_TARGET, skipped.code(),
                "跳过要带码，否则报表按码聚合时这一条落进「其它」，等于没记；"
                        + "而且必须与注入阶段那条共用同一枚码——同一件事两个码会被读成两种缺陷");
        assertEquals(TARGET, skipped.target());
        assertEquals("examplemod", skipped.declaredBy());

        String reason = skipped.reason();
        assertTrue(reason.startsWith(MixinPreflight.OPTIONAL_SKIP_STAGE_CONFIG),
                "两个阶段共用一个码，靠「阶段=配置级」这一栏区分，读台账的人才知道整条配置没生效：" + reason);
        assertTrue(reason.contains("required=false"), "理由要写出是 required=false 才允许跳过：" + reason);
        assertTrue(reason.contains("MIXIN_TARGET_MEMBER_UNRESOLVED"),
                "理由要带注册表给出的具体解析码，读的人才能独立复核：" + reason);
        assertTrue(reason.contains("coverage=") || reason.contains("coverage"),
                "理由要带覆盖度证据（我们的视野从哪来）：" + reason);
    }

    @Test
    void optionalSkipAndRequiredRefusalNeverShareACode() {
        MixinPreflight.Result.Refused refused = assertInstanceOf(MixinPreflight.Result.Refused.class, run(true));

        assertNotEquals(dev.unimute.failure.LedgerCodes.SKIPPED_OPTIONAL_TARGET, refused.refusals().get(0).code(),
                "required=true 是模组声明落空，required=false 是上游允许的缺席：两者混成一个码，"
                        + "报表上就分不出「模组写错了」与「这条本来可以没有」");
        assertInstanceOf(MixinPreflight.Result.Accepted.class, run(false),
                "同一个缺失目标在 required=false 下必须整件放行，只留一条跳过记录");
    }
}
