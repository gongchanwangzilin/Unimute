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
 * 注解上的 {@code require=N} 是「至少 N 处匹配」的硬断言：匹配数不足必须拒，而且拒的那一行要写出两个数。
 *
 * <p>两条用例的唯一变量是宿主方法里同一条调用的出现次数（1 处 ⇒ 不足 / 2 处 ⇒ 够）。判据对齐上游：
 * 计数不满足是**硬失败**（{@code InjectionInfo#setMinRequired} 之后 {@code require} 不满足即整类应用失败），
 * 所以它落在拒绝桶、归因为模组缺陷，而不是「我方还没实现」的缺口。
 *
 * <p>为什么两个数必须出现在同一行：只写「数量不符」时，读日志的人要知道差多少就只能回去数目标方法里的指令，
 * 而那条路径正是他此刻打不开的地方。
 */
class RequireCountRefusalTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.RequireMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    /** {@code @Inject(method = "run()V", at = @At("INVOKE", target = SINK_CALL), require = 2)}。 */
    private static InjectionEngine.Outcome apply(int matches) {
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler(
                                "onMix",
                                "(" + CALLBACK_INFO + ")V",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT,
                                elements -> elements
                                        .selectors("run()V")
                                        .at("INVOKE", SINK_CALL)
                                        .number("require", 2))
                        .build());
        return InjectionEngine.apply(
                List.of(mixin),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host(
                                        "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", matches))),
                        Map.of()));
    }

    @Test
    void requireTwoWithOneMatchIsRefusedAndTheLineCarriesBothNumbers() {
        InjectionEngine.Outcome outcome = apply(1);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        List<InjectionEngine.LedgerEntry> offending = refused.stream()
                .filter(entry -> "MIXIN_REQUIRE_COUNT_UNMET".equals(entry.code()))
                .toList();
        assertEquals(
                1,
                offending.size(),
                "require 不足是模组声明的硬失败，归模组缺陷，码不沿用台账事件码: " + outcome.ledger());
        assertTrue(
                refused.stream().anyMatch(entry -> "INJECTION_CLASS_ROLLED_BACK".equals(entry.code())),
                "整类回退要留一行自己的码：原因与「被连累」按码聚合时不许算成一类: " + outcome.ledger());
        assertTrue(
                offending.get(0).detail().contains("require=2"),
                "要求几处要出现在行里: " + offending.get(0).detail());
        assertTrue(
                offending.get(0).detail().contains("matched=1"),
                "实际匹配几处要出现在同一行里: " + offending.get(0).detail());
        assertFalse(outcome.complete(), "计数不足是硬失败：这一件没有落地");
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).isEmpty(), "不许留 APPLIED: " + outcome.ledger());
    }

    @Test
    void requireTwoWithTwoMatchesApplies() {
        InjectionEngine.Outcome outcome = apply(2);

        assertTrue(
                outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "两处都匹配时不许拒: " + outcome.ledger());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.complete(), "两处都落地时这一件是完整的");
    }
}
