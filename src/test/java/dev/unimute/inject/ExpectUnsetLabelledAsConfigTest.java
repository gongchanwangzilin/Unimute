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
 * 「下界从哪儿来」这一行必须与真正用来判的那个数一致：{@code expect < 0} 是「没写」。
 *
 * <p>上游注解 {@code expect} 的缺省值是 {@code -1}，含义就是「没写」；写成 {@code -1} 与不写等价。
 * 判据（{@code arg/CountRequirement#bounds}）本来就是这么做的，但理由行里那个 {@code source=…} 当时
 * 只看「有没有这个值」——于是 {@code @ModifyArg(expect = -1)} 加配置级 {@code defaultRequire=2}、
 * 实际落 1 处时，台账会写成「{@code require=2 … source=EXPECT}」：数字来自配置、来源标成注解。
 *
 * <p>这一行是有人要相信我们那句「是模组的计数写错了」时唯一的依据，自相矛盾比没有更糟。
 * 本用例钉两件事：结局是按<b>配置</b>的 2 判的，来源也写 {@code CONFIG}。
 */
class ExpectUnsetLabelledAsConfigTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.ExpectUnsetMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix(II)V";

    /** 宿主里只有一处 {@code Sink.mix(II)V}，配置要求两处：不足是硬失败。 */
    private static InjectionEngine.Outcome apply(int expect) {
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler("onArg", "(I)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.MODIFY_ARG, elements -> elements
                                        .selectors("run()V")
                                        .at("INVOKE", SINK_CALL, 0)
                                        .number("index", 0)
                                        .number("expect", expect))
                        .build(),
                2);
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
    void expectUnsetTakesTheConfigBoundAndSaysSo() {
        InjectionEngine.Outcome outcome = apply(-1);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertFalse(refused.isEmpty(),
                "expect = -1 等于没写，下界取配置的 2：只落 1 处必须拒；实际台账: " + outcome.ledger());
        InjectionEngine.LedgerEntry entry = refused.stream()
                .filter(candidate -> dev.unimute.failure.Refusals.MIXIN_REQUIRE_COUNT_UNMET.equals(candidate.code()))
                .findFirst()
                .orElseThrow(() -> new AssertionError(
                        "拒绝码必须是 MIXIN_REQUIRE_COUNT_UNMET，实际台账: " + outcome.ledger()));
        assertTrue(entry.detail().contains("require=2"),
                "下界要写出配置的 2；实际: " + entry.detail());
        assertTrue(entry.detail().contains("matched=1"),
                "实际落到的处数要写出来；实际: " + entry.detail());
        assertTrue(entry.detail().contains("source=CONFIG(default=2)"),
                "来源必须写配置——数字来自配置而来源写成 EXPECT 就是自相矛盾；实际: " + entry.detail());
    }

    @Test
    void expectZeroIsAttributedToTheAnnotationNotToTheConfig() {
        InjectionEngine.Outcome outcome = apply(0);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertFalse(refused.isEmpty(), "expect = 0 要求恰好 0 处，落 1 处必须拒；实际台账: " + outcome.ledger());
        assertEquals(dev.unimute.inject.arg.ArgRefusalCode.POINT_EXPECT_MISMATCH.name(),
                refused.get(0).code(), "写了的 expect 由解析期判，码指向断言不符；实际: " + outcome.ledger());
    }
}
