package dev.unimute.inject.arg;

import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 选择器形态的合法性与处置都来自 {@link dev.unimute.preflight.selector.SelectorShapes}，
 * 本类钉住"合法而没承载 → 缺口（其余声明照常加载）"与"形态不成立 → 拒绝"这两条边界。
 *
 * <p>放宽前排除了什么：这里三条用例在改动前有两条落在「拒绝」，即整类不承载——
 * 一条是裸名 {@code call}（上游 {@code MemberInfo.parse} 允许描述符缺席，按名字匹配全部重载），
 * 一条是量词 {@code method_1*}（上游按 {@code Quantifier} 全部匹配）。把上游允许的写法判成模组写错，
 * 就是误杀；现在它们只让自己那条声明缺席，并且缺席这件事带码留在 {@link ArgParseResult.Accepted#gaps()}。
 */
class ArgSelectorGapTest {

    private static final String HOST = "com.example.host.Sink";
    private static final String INVOKE_TARGET = "Lcom/example/host/Sink;ping()V";

    @Test
    void bareNameSelectorIsAGapAndTheOtherDeclarationOfTheSameClassStillPlans() {
        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.PairMixin")
                        .targets(HOST)
                        .handler("onBare", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call")
                                .at("INVOKE", INVOKE_TARGET)
                                .index(0))
                        .handler("onExact", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", INVOKE_TARGET)
                                .index(0))
                        .build()));

        assertEquals(1, accepted.plans().size(), accepted.plans().toString());
        assertEquals("call", accepted.plans().get(0).targetMethod());
        assertEquals(List.of(ArgGapCode.SELECTOR_WITHOUT_DESCRIPTOR_UNSUPPORTED),
                accepted.gaps().stream().map(ArgGap::code).toList());
        ArgGap gap = accepted.gaps().get(0);
        assertEquals("onBare(I)I", gap.declaration());
        assertTrue(gap.reason().contains("\"call\""), gap.reason());
    }

    @Test
    void quantifiedSelectorIsAGapWithTheShapeCode() {
        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.WildcardMixin")
                        .targets(HOST)
                        .handler("onWildcard", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("method_1*")
                                .at("INVOKE", INVOKE_TARGET)
                                .index(0))
                        .build()));

        assertEquals(List.of(), accepted.plans());
        assertEquals(List.of(ArgGapCode.SELECTOR_SHAPE_UNIMPLEMENTED),
                accepted.gaps().stream().map(ArgGap::code).toList());
        assertTrue(accepted.gaps().get(0).reason().contains("method_1*"), accepted.gaps().get(0).reason());
    }

    @Test
    void malformedSelectorIsStillARefusal() {        ArgParseResult.Rejected rejected = assertInstanceOf(ArgParseResult.Rejected.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.BrokenMixin")
                        .targets(HOST)
                        .handler("onBroken", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("tick(")
                                .at("INVOKE", INVOKE_TARGET)
                                .index(0))
                        .build()));

        assertEquals(List.of(ArgRefusalCode.SELECTOR_MALFORMED),
                rejected.refusals().stream().map(ArgRefusal::code).toList());
    }

    /**
     * 形态表的洞：{@code Sink.mix}（owner 用点号分隔、描述符缺席）是上游 {@code MemberInfo.parse} 认的写法
     * （{@code MemberInfo.java:896-902} 按最后一个点拆 owner 与 name），但 {@link dev.unimute.preflight.selector.SelectorShapes}
     * 没有这一行，把它判成 {@code MALFORMED}/{@code REFUSE}。这条归 L3 补行；补上之前这里保持拒绝，
     * 本层不另写一份「这个写法其实合法」的判断——两处各判一次就是漂移的来源。
     *
     * <p>带描述符的点号写法（{@code Sink.mix()V}）不受影响：承载在前、问表在后，我们装得下的就不问表。
     */
    @Test
    void dottedOwnerWithoutDescriptorFollowsTheShapeTableAndIsRefused() {
        ArgParseResult.Rejected rejected = assertInstanceOf(ArgParseResult.Rejected.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.DottedMixin")
                        .targets(HOST)
                        .handler("onDotted", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", "Sink.mix")
                                .index(0))
                        .build()));

        assertEquals(List.of(ArgRefusalCode.AT_TARGET_MALFORMED),
                rejected.refusals().stream().map(ArgRefusal::code).toList());
    }

    @Test
    void dottedOwnerWithDescriptorIsCarriedBecauseWeCanCarryIt() {
        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.DottedExactMixin")
                        .targets(HOST)
                        .handler("onDottedExact", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", "Sink.mix()V")
                                .index(0))
                        .build()));

        assertEquals(1, accepted.plans().size(), accepted.plans().toString());
        // @At.target 是**注入点**，不是承载方法：注入发生在宿主方法 call 内部，被改的是那次 Sink.mix() 调用
        // 传过去的那一格。Sink.mix()V 由计划的注入点字段承载，由另一条断言守着——这里不许把它当成 targetMethod。
        assertEquals("call", accepted.plans().get(0).targetMethod());
        assertEquals("()V", accepted.plans().get(0).targetDescriptor());
    }
}
