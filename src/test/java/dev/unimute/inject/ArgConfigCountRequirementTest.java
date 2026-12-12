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
 * 实参族的**配置级**计数要求：{@code injectors.defaultRequire = N} 对 {@code @ModifyArg} 一族也该核。
 *
 * <p>为什么单独立一条：实参族的注解级 {@code require}/{@code expect} 在 {@code ArgPointResolver} 里判，
 * 而配置级下界只有 {@code InjectionEngine} 那一侧知道（它按 mixin 配置逐份取）。注入点族的类级核对
 * 只遍历 {@code InjectTransform} 的落点，实参族走的是另一条组装路径——两条路的差别如果没人用输入量过，
 * 「这条配置要求 2 处、只落 1 处」就会被静默接受：模组少了功能，而台账写 APPLIED。
 *
 * <p>断言按**该有的结局**写（与注入点族一致：计数不符是硬失败，`MIXIN_REQUIRE_COUNT_UNMET`，
 * 理由里两个数都要在）。此用例先只钉事实，不改产品。
 */
class ArgConfigCountRequirementTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.ArgConfigCountMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix(II)V";

    /** 宿主里只有**一处** {@code Sink.mix(II)V}；配置要求两处。 */
    private static InjectionEngine.Outcome apply(int defaultRequire) {
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler("onArg", "(I)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.MODIFY_ARG, elements -> elements
                                        .selectors("run()V")
                                        .at("INVOKE", SINK_CALL, 0)
                                        .number("index", 0))
                        .build(),
                defaultRequire);
        return InjectionEngine.applyPerSource(
                List.of(mixin),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host("run", "()V", visitor -> {
                                    visitor.visitInsn(Opcodes.ICONST_1);
                                    visitor.visitInsn(Opcodes.ICONST_2);
                                    visitor.visitMethodInsn(Opcodes.INVOKESTATIC, SINK, "mix", "(II)V", false);
                                    visitor.visitInsn(Opcodes.RETURN);
                                })),
                        Map.of()));
    }

    @Test
    void configBoundAboveTheLandedCountIsRefusedWithBothNumbers() {
        InjectionEngine.Outcome outcome = apply(2);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertFalse(refused.isEmpty(),
                "配置要求 2 处、只落 1 处是计数不符，必须带码拒绝；现在实际是: " + outcome.ledger());
        InjectionEngine.LedgerEntry entry = refused.stream()
                .filter(candidate -> dev.unimute.failure.Refusals.MIXIN_REQUIRE_COUNT_UNMET.equals(candidate.code()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "拒绝码必须是 MIXIN_REQUIRE_COUNT_UNMET（计数不符），实际台账: " + outcome.ledger()));
        assertEquals(1, entry.detail().split("require=2").length - 1,
                "理由里要写出配置要求的处数: " + entry.detail());
        assertTrue(entry.detail().contains("matched=1"), "理由里要写出实际落到的处数: " + entry.detail());
        assertTrue(outcome.transformedClasses().isEmpty(), "计数不符时一条字节码都不许交回去");
    }

    @Test
    void configBoundSatisfiedByTheLandedCountIsApplied() {
        InjectionEngine.Outcome outcome = apply(1);

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "要求 1 处、实际 1 处必须落地: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
        assertFalse(outcome.transformedClasses().isEmpty(), "落成时必须带回改写后的字节");
    }
}
