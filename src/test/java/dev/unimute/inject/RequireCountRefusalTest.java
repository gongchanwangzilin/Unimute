package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 注入点的计数下界：「注解上的 {@code require}」与「配置级的 {@code defaultRequire}」都要被强制。
 *
 * <p>两条用例的唯一变量是宿主方法里同一条调用的出现次数（1 处 ⇒ 不足 / 2 处 ⇒ 够）。判据对齐上游：
 * 计数不满足是**硬失败**（{@code InjectionInfo#setMinRequired} 之后不满足即整类应用失败），所以它落在拒绝桶、
 * 归因为模组缺陷，不是「我方还没实现」的缺口。
 *
 * <p>第三条用例钉另一件事：**逐份配置的下界与全局下界必须同结论**。同输入走两条入口得出两种判决，
 * 就是「测试走 A、产品走 B」那条老账——注入这一栏最贵的一类假绿。
 *
 * <p>为什么两个数必须出现在同一行：只写「数量不符」时，读日志的人要知道差多少就得回去数目标方法里的指令，
 * 而那条路径正是他此刻打不开的地方。
 */
class RequireCountRefusalTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.RequireMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    /** {@code @Inject(method = "run()V", at = @At("INVOKE", target = SINK_CALL))}，可选注解上的 {@code require}。 */
    private static InjectionEngine.MixinSource source(Integer annotationRequire, int defaultRequire) {
        return new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler(
                                "onMix",
                                "(" + CALLBACK_INFO + ")V",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT,
                                elements -> {
                                    MixinFixture.Elements at = elements.selectors("run()V").at("INVOKE", SINK_CALL);
                                    if (annotationRequire != null) {
                                        at.number("require", annotationRequire);
                                    }
                                })
                        .build(),
                defaultRequire);
    }

    /** 宿主方法 {@code run()V} 里同一条静态调用的出现次数就是「匹配到几处」。 */
    private static InjectionEngine.Targets targets(int matches) {
        return new InjectionEngine.Targets(
                Map.of(
                        HOST.replace('.', '/'),
                        TransformFixtures.host(
                                "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", matches))),
                Map.of());
    }

    private static List<InjectionEngine.LedgerEntry> refusedWithRequirementCode(InjectionEngine.Outcome outcome) {
        return outcome.of(InjectionEngine.Status.REFUSED).stream()
                .filter(entry -> "MIXIN_REQUIRE_COUNT_UNMET".equals(entry.code()))
                .toList();
    }

    @Test
    void requireTwoWithOneMatchIsRefusedAndTheLineCarriesBothNumbers() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(List.of(source(2, 0)), targets(1));

        List<InjectionEngine.LedgerEntry> offending = refusedWithRequirementCode(outcome);
        assertEquals(
                1,
                offending.size(),
                "require 不足是模组声明的硬失败，归模组缺陷，码不沿用台账事件码: " + outcome.ledger());
        assertTrue(
                outcome.of(InjectionEngine.Status.REFUSED).stream()
                        .anyMatch(entry -> "INJECTION_CLASS_ROLLED_BACK".equals(entry.code())),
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
        InjectionEngine.Outcome outcome = InjectionEngine.apply(List.of(source(2, 0)), targets(2));

        assertTrue(
                outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "两处都匹配时不许拒: " + outcome.ledger());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.complete(), "两处都落地时这一件是完整的");
    }

    @Test
    void configurationLevelBoundIsEnforcedAndBothEntrancesAgree() {
        InjectionEngine.Outcome perSource =
                InjectionEngine.applyPerSource(List.of(source(null, 2)), targets(1));
        InjectionEngine.Outcome global = InjectionEngine.apply(List.of(source(null, 2)), targets(1), 2);

        assertEquals(
                1,
                refusedWithRequirementCode(perSource).size(),
                "配置级 defaultRequire 没写 require 也要被强制: " + perSource.ledger());
        assertEquals(
                global.ledger().stream().map(InjectionEngine.LedgerEntry::code).toList(),
                perSource.ledger().stream().map(InjectionEngine.LedgerEntry::code).toList(),
                "同输入走逐份入口与全局入口，码序列必须一致: perSource=" + perSource.ledger()
                        + " global=" + global.ledger());
        assertEquals(global.complete(), perSource.complete(), "两条路的判决必须一致");
    }

    @Test
    void perSourceEntranceRefusesASourceWithoutADeclaredBound() {
        InjectionEngine.MixinSource undeclared =
                new InjectionEngine.MixinSource(MIXIN, source(null, 0).bytes());

        IllegalArgumentException thrown = assertThrows(
                IllegalArgumentException.class,
                () -> InjectionEngine.applyPerSource(List.of(undeclared), targets(1)),
                "没给出下界的 source 进逐份入口必须停下：下界缺失是我们的接线错，不是「不要求」");

        assertTrue(thrown.getMessage().contains(MIXIN), "要指名是哪一份 source 缺下界: " + thrown.getMessage());
    }
}
