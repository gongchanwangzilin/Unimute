package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.arg.ArgRefusalCode;
import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code expect = 0} 的含义：<b>恰好 0 处</b>，不是「没写」，也不是「随便」。
 *
 * <p>上游 {@code @Inject.expect} 的缺省值是 {@code -1}（含义「没写」），所以 {@code 0} 是一个真实取值：
 * 作者写下它就等于要求「这条注入一处都不许匹配」。此前解析期把 {@code expect = 0} 当成许可，
 * 落地期那份判据（{@code CountRequirement}）却把它当「至多 0 处」——同一个声明、同一份输入，两个判据结论相反，
 * 结局取决于谁先跑。这条用例把口径钉在「恰好 0 处」这一侧，两向各一条，唯一变量是注解里写没写 {@code expect}。
 */
class ExpectZeroCountTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.ExpectZeroMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix(II)V";

    /** 宿主里只有一处 {@code Sink.mix(II)V}；{@code expect} 是唯一变量。 */
    private static InjectionEngine.Outcome apply(boolean expectWritten) {
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler("onArg", "(I)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.MODIFY_ARG, elements -> {
                                    MixinFixture.Elements selected = elements
                                            .selectors("run()V")
                                            .at("INVOKE", SINK_CALL, 0)
                                            .number("index", 0);
                                    if (expectWritten) {
                                        selected.number("expect", 0);
                                    }
                                })
                        .build(),
                0);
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
    void expectZeroWithOneMatchIsRefused() {
        InjectionEngine.Outcome outcome = apply(true);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertFalse(refused.isEmpty(),
                "写了 expect = 0 就是要求「一处都不许匹配」，匹配到一处必须拒绝；实际台账: " + outcome.ledger());
        assertEquals(ArgRefusalCode.POINT_EXPECT_MISMATCH.name(), refused.get(0).code(),
                "拒绝码要指向「与 expect 断言不符」这件事；实际台账: " + outcome.ledger());
        assertTrue(refused.get(0).detail().contains("恰好 0 处"),
                "理由里要写出作者要求的处数：0（expect 是精确断言）；实际: " + refused.get(0).detail());
        assertTrue(outcome.transformedClasses().isEmpty(), "断言不符时一条字节码都不许交回去");
    }

    @Test
    void noExpectOnTheSameFixtureIsApplied() {
        InjectionEngine.Outcome outcome = apply(false);

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "同一份输入，只有「写没写 expect」不同：没写就该照常落地；实际台账: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
        assertFalse(outcome.transformedClasses().isEmpty(), "落成时必须带回改写后的字节");
    }
}
