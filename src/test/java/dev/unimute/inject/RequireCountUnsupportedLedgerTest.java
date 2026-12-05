package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 配置级 {@code defaultRequire: N}（N&gt;1）：模组的要求是合法的，但**本骨架没有一处按 N 判**。
 *
 * <p>三条路都不许走，这条用例钉的是第四条：
 *
 * <ul>
 *   <li>静默按 1 处理——要求 2 处的配置只落 1 处，玩家少了功能而台账里什么都没有；</li>
 *   <li>按 N 判——拿一个我们没实现的判据当硬失败，正常模组被整类回退；</li>
 *   <li>整件拒绝——把我们的债变成玩家的墙；</li>
 *   <li><b>记一行缺口、字节码按「至少一处」真的落地</b>：台账与实现说的是同一件事。</li>
 * </ul>
 *
 * <p>零匹配那一档不归这里管：要求 2 处、一处都没匹配到时仍按 {@code MIXIN_REQUIRE_COUNT_UNMET} 拒，
 * 并在理由里写出真实的 {@code require=2 matched=0}（见 {@code ZeroMatchCountRefusalTest}）。
 */
class RequireCountUnsupportedLedgerTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.RequireCountUnsupportedMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    /** 宿主里有一条匹配的调用，配置要求两处：落成 1 处，缺口记一行，注入照常落地。 */
    private static InjectionEngine.Outcome apply(int defaultRequire) {
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler(
                                "onMix",
                                "(" + CALLBACK_INFO + ")V",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT,
                                elements -> elements.selectors("run()V").at("INVOKE", SINK_CALL))
                        .build(),
                defaultRequire);
        return InjectionEngine.applyPerSource(
                List.of(mixin),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host(
                                        "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", 1))),
                        Map.of()));
    }

    @Test
    void configCountAboveOneIsRecordedAsADebtAndTheInjectionStillLands() {
        InjectionEngine.Outcome outcome = apply(2);

        List<InjectionEngine.LedgerEntry> gaps =
                outcome.ledger().stream().filter(entry -> LedgerCodes.MIXIN_REQUIRE_COUNT_UNSUPPORTED
                        .equals(entry.code())).toList();
        assertEquals(1, gaps.size(), "这份配置的计数要求没实现，必须留一行债: " + outcome.ledger());
        InjectionEngine.LedgerEntry gap = gaps.get(0);
        assertEquals(InjectionEngine.Status.SKIPPED, gap.status(),
                "它是缺口（继续加载、摘要里吵一行），不是拒绝: " + gap.describe());
        assertTrue(gap.detail().contains("defaultRequire=2"),
                "理由里要写出配置里那个真实数字，否则读的人不知道哪一份配置要求了几处: " + gap.detail());
        assertTrue(gap.detail().contains("不是模组写错"), gap.detail());

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "落成一处就要落地一处：不许因为配置要求两处就整类回退: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "计数要求没实现是我们的债，不许变成对模组的拒绝: " + outcome.ledger());
        assertFalse(outcome.transformedClasses().isEmpty(), "字节码必须真的被改写");
    }

    @Test
    void configBoundOfOneLeavesNoDebtLine() {
        InjectionEngine.Outcome outcome = apply(1);

        assertTrue(outcome.ledger().stream()
                .noneMatch(entry -> LedgerCodes.MIXIN_REQUIRE_COUNT_UNSUPPORTED.equals(entry.code())),
                "下界为 1 时没有「判不了」这回事，不许挂一行债: " + outcome.ledger());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
    }
}
