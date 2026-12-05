package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code require = -1} / {@code expect = -1} 是<b>注解自己的缺省值</b>，写成它等于没写。
 *
 * <p>上游三个计数元素的缺省都是 {@code -1}：{@code require = -1} 表示用配置的 {@code defaultRequire}、
 * {@code expect = -1} 表示不断言、{@code allow = -1} 表示没有上限。作者显式写出 {@code -1} 是完全合法的写法。
 * 此前实参族把任何负数当「负值没有定义」拒绝，等于把合法写法判成不支持的形态——玩家看到「加载器报错」，
 * 模组作者却什么都没写错。这类误杀比缺口贵：它把责任推给了没写错的人。
 *
 * <p>两向各一条，唯一变量是「写没写这个元素」：
 * <ul>
 *   <li>{@code expect = -1} 与不写 {@code expect} 结局完全相同（都落地）；</li>
 *   <li>{@code require = -1} 不是「至少 -1 处」而是「回落到配置级下界」——配置要 2 处、只落 1 处必须拒。</li>
 * </ul>
 */
class CountMinusOneMeansUnsetTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix(II)V";

    /** 宿主里只有一处 {@code Sink.mix(II)V}；{@code expect} 写不写、写几是唯一变量。 */
    private static InjectionEngine.Outcome apply(OptionalInt expect, OptionalInt require, int defaultRequire) {
        String mixinClass = "bench.MinusOneMixin";
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                mixinClass,
                MixinFixture.of(mixinClass)
                        .targets(HOST)
                        .handler("onArg", "(I)I", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.MODIFY_ARG, elements -> {
                                    MixinFixture.Elements selected = elements
                                            .selectors("run()V")
                                            .at("INVOKE", SINK_CALL, 0)
                                            .number("index", 0);
                                    expect.ifPresent(value -> selected.number("expect", value));
                                    require.ifPresent(value -> selected.number("require", value));
                                })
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
    void expectMinusOneIsTheSameAsNotWritingIt() {
        InjectionEngine.Outcome written = apply(OptionalInt.of(-1), OptionalInt.empty(), 0);
        InjectionEngine.Outcome absent = apply(OptionalInt.empty(), OptionalInt.empty(), 0);

        assertEquals(1, written.of(InjectionEngine.Status.APPLIED).size(),
                "expect = -1 等于没写，一处匹配就该落地；实际台账: " + written.ledger());
        assertTrue(written.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "写 -1 不是不支持的形态，不许拒绝；实际台账: " + written.ledger());
        assertEquals(absent.of(InjectionEngine.Status.APPLIED).size(),
                written.of(InjectionEngine.Status.APPLIED).size(),
                "同一夹具上「写 -1」与「不写」的结局必须相同");
        assertFalse(written.transformedClasses().isEmpty(), "落成了就要交回改写后的字节");
    }

    @Test
    void requireMinusOneFallsBackToTheConfigBound() {
        InjectionEngine.Outcome outcome = apply(OptionalInt.empty(), OptionalInt.of(-1), 2);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertFalse(refused.isEmpty(),
                "require = -1 是「用配置的下界」，配置要 2 处、只落 1 处必须拒；实际台账: " + outcome.ledger());
        assertEquals(dev.unimute.failure.Refusals.MIXIN_REQUIRE_COUNT_UNMET, refused.get(0).code(),
                "拒绝码要指向计数不足；实际台账: " + outcome.ledger());
        assertTrue(refused.get(0).detail().contains("source=CONFIG(default=2)"),
                "理由里要写出下界来自配置；实际: " + refused.get(0).detail());
    }
}
