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
 * 「目标在、注入点一处都没匹配」的结局由**计数下界**决定，不由「零匹配」这件事本身决定。
 *
 * <p>下界来自三处，结局只有两种：配置的 {@code defaultRequire}（或注解的 {@code require}）是 0 ⇒ 上游
 * fail soft，跳过并带 {@code AT_TARGET_ABSENT_IN_METHOD}；大于 0 ⇒ 上游硬失败，落 {@code
 * MIXIN_REQUIRE_COUNT_UNMET}，并在同一行写清「要求几处、实际几处」。
 *
 * <p>两条用例的唯一变量是配置级下界（{@code defaultRequire} = 2 / 0），宿主与 Mixin 逐字相同。
 * 此前下界大于 0 的零匹配会落到定位期的 {@code AT_TARGET_ABSENT_IN_METHOD} 上，读日志的人分不出
 * 「我们要求 2 处、一处都没找到」与「本来就可以没有」——那正是玩家要问的那句话。
 */
class ZeroMatchCountRefusalTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.ZeroMatchCountMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    /** 注解上不写 {@code require}，下界只从配置来。 */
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
        // 走逐份入口：apply(List, Targets) 用全局 DEFAULT_REQUIRE 0，MixinSource 上写的下界在那条路上不生效，
        // 用它测配置级下界等于测了个不存在的路径。
        return InjectionEngine.applyPerSource(
                List.of(mixin),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host(
                                        "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", 0))),
                        Map.of()));
    }

    @Test
    void configDefaultRequireBelowBoundIsACountRefusalWithBothNumbers() {
        InjectionEngine.Outcome outcome = apply(2);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), outcome.ledger().toString());
        assertEquals("MIXIN_REQUIRE_COUNT_UNMET", refused.get(0).code(),
                "下界大于 0 的零匹配是「计数不足」，不是「缺席被宽容」: " + outcome.ledger());
        assertTrue(refused.get(0).detail().contains("require=2"), refused.get(0).detail());
        assertTrue(refused.get(0).detail().contains("matched=0"), refused.get(0).detail());
        assertTrue(outcome.of(InjectionEngine.Status.SKIPPED).isEmpty(),
                "同一次落空不许既记拒绝又记跳过: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).isEmpty(), outcome.ledger().toString());
        assertFalse(outcome.complete(), "计数不足是硬失败，这一件不完整");
    }

    @Test
    void configDefaultRequireZeroKeepsTheSkipAndNeverRefuses() {
        InjectionEngine.Outcome outcome = apply(0);

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        assertEquals("AT_TARGET_ABSENT_IN_METHOD", skipped.get(0).code(),
                "下界为 0 时上游 fail soft，零匹配只让这一处缺席: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), "下界为 0 不许拒绝: "
                + outcome.ledger());
    }

    /**
     * 这条判据最容易被后人放宽的一格：只把「理由全是 {@code AT_TARGET_ABSENT_IN_METHOD}」的落空改判成计数不足。
     *
     * <p>选择器指的是目标类里不存在的方法时，解析期就按这个更具体的事实拒（台账码 {@code TARGET_MEMBER_UNRESOLVED}），
     * 计数下界再大也不许把它改判成 {@code MIXIN_REQUIRE_COUNT_UNMET}——那是拿「计数不足」掩盖「目标根本没解析到」，
     * 读日志的人会去调 {@code require}，而真正该查的是选择器。
     */
    @Test
    void aDifferentLocateReasonIsNeverReclassifiedAsACountRefusal() {
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler(
                                "onMix",
                                "(" + CALLBACK_INFO + ")V",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT,
                                elements -> elements.selectors("absent()V").at("HEAD"))
                        .build(),
                2);
        InjectionEngine.Outcome outcome = InjectionEngine.applyPerSource(
                List.of(mixin),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host(
                                        "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", 0))),
                        Map.of()));

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), outcome.ledger().toString());
        assertEquals("TARGET_MEMBER_UNRESOLVED", refused.get(0).code(),
                "落空原因是「方法不存在」时不许改判成计数不足: " + outcome.ledger());
    }
}
