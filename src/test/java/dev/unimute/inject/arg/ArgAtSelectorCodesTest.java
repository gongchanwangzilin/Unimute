package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code @At(target=…)} 上的选择器装不下时，产品路必须**把它记下来**（缺口或拒绝 + 已登记的码），不许静默。
 *
 * <p>这一条原先钉在一个不发货的入口上：{@code SelectorShapes.decisionOf(selector, Where)} 零产品调用，
 * 唯一读者就是那条用例，而它当时是两个 {@code SELECTOR_DESCRIPTOR_UNDECLARED_*} 码的唯一产出点——
 * 于是台账按码聚合永远是 0 条，界面上看起来「没有这种形态」。那两个码连同入口一起删了，
 * 因为 {@code @At} 没有 {@code kind} 元素（垫片 {@code At.java} 的成员表里没有它），
 * 而 {@code args} 形态在产品路上走的是另一条处置（非 CONSTANT 注入点上直接拒绝）。
 *
 * <p>所以这里钉的换成产品路自己会产出的三枚：缺描述符落缺口、量词/正则落缺口、形态不成立落拒绝。
 * 三者结局不同，混成一个码就等于把「我们没实现」记成「模组写错」。
 */
class ArgAtSelectorCodesTest {

    private static final String HOST = "com.example.host.Sink";
    private static final String INVOKE_TARGET = "Lcom/example/host/Sink;ping()V";

    @Test
    void descriptorlessTargetIsAGapAndTheExactDeclarationOfTheSameClassStillPlans() {
        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.AtBareMixin")
                        .targets(HOST)
                        .handler("onBare", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", "mix")
                                .index(0))
                        .handler("onExact", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", INVOKE_TARGET)
                                .index(0))
                        .build()));

        assertEquals(1, accepted.plans().size(), accepted.plans().toString());
        assertEquals(List.of(ArgGapCode.AT_TARGET_WITHOUT_DESCRIPTOR_UNSUPPORTED),
                accepted.gaps().stream().map(ArgGap::code).toList());
        ArgGap gap = accepted.gaps().get(0);
        assertEquals("onBare(I)I", gap.declaration());
        assertTrue(gap.reason().contains("\"mix\""), gap.reason());
    }

    @Test
    void quantifiedTargetIsAGapWithTheShapeCode() {
        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.AtWildcardMixin")
                        .targets(HOST)
                        .handler("onWildcard", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", "method_1*")
                                .index(0))
                        .build()));

        assertEquals(List.of(), accepted.plans());
        assertEquals(List.of(ArgGapCode.AT_TARGET_SHAPE_UNIMPLEMENTED),
                accepted.gaps().stream().map(ArgGap::code).toList());
        assertTrue(accepted.gaps().get(0).reason().contains("method_1*"), accepted.gaps().get(0).reason());
    }

    @Test
    void malformedTargetIsARefusalNotAGap() {
        ArgParseResult.Rejected rejected = assertInstanceOf(ArgParseResult.Rejected.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.AtBrokenMixin")
                        .targets(HOST)
                        .handler("onBroken", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", "tick(")
                                .index(0))
                        .build()));

        assertEquals(List.of(ArgRefusalCode.AT_TARGET_MALFORMED),
                rejected.refusals().stream().map(ArgRefusal::code).toList());
    }
}
