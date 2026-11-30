package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/**
 * {@code @ModifyArg} 的落地用例：显式实参序号、Mixin 的 {@code index=-1} 自动模式、越界/类型不符/不唯一，
 * 以及"at 必须是 INVOKE"这条规则。宿主 {@code call()V}：
 * <pre>
 * 0 iconst 1
 * 1 iconst 2
 * 2 invokestatic Sink.mix(II)V
 * 3 return
 * </pre>
 */
class ModifyArgTest {

    private static final String HOST = "com.example.host.RenderBridge";
    private static final String SINK = "com/example/host/Sink";
    private static final String MIX = "Lcom/example/host/Sink;mix(II)V";
    private static final String MIX_OBJ = "Lcom/example/host/Sink;mix(Ljava/lang/String;I)V";

    private static byte[] host() {
        return ArgFixture.host(HOST)
                .staticMethod("call", "()V", steps -> steps
                        .iconst(1)
                        .iconst(2)
                        .invokeStatic(SINK, "mix", "(II)V")
                        .returnVoid())
                .build();
    }

    private static byte[] objectHost() {
        return ArgFixture.host(HOST)
                .staticMethod("call", "()V", steps -> steps
                        .aconstNull()
                        .iconst(1)
                        .invokeStatic(SINK, "mix", "(Ljava/lang/String;I)V")
                        .returnVoid())
                .build();
    }

    private static byte[] mixin(String handlerDescriptor, int atOrdinal,
            Consumer<ArgFixture.Elements> extra) {
        return ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArg", handlerDescriptor, ArgFixture.MODIFY_ARG, elements -> {
                    elements.selectors("call()V");
                    elements.at("INVOKE", MIX, atOrdinal);
                    extra.accept(elements);
                })
                .build();
    }

    private static ArgPlan plan(byte[] mixinBytes) {
        ArgParseResult result = new ArgInjectionParser().parse(mixinBytes);
        return assertInstanceOf(ArgParseResult.Accepted.class, result).plans().get(0);
    }

    private static List<ArgRefusal> parseRefusals(byte[] mixinBytes) {
        ArgParseResult result = new ArgInjectionParser().parse(mixinBytes);
        return assertInstanceOf(ArgParseResult.Rejected.class, result).refusals();
    }

    private static List<ArgRefusal> resolveRefusals(ArgPlan plan, byte[] hostBytes) {
        ArgResolveResult result = new ArgPointResolver().resolve(plan, hostBytes);
        return assertInstanceOf(ArgResolveResult.Refused.class, result).refusals();
    }

    @Test
    void explicitIndexPinsTheArgumentAndTheInvocationInstruction() {
        ArgPlan plan = plan(mixin("(I)I", 0, elements -> elements.index(1)));

        ArgPoint point = assertInstanceOf(ArgResolveResult.Resolved.class,
                new ArgPointResolver().resolve(plan, host())).points().get(0);

        assertEquals(2, point.instructionIndex());
        assertEquals(1, point.argumentIndex().orElseThrow());
        assertTrue(point.match().contains("Sink.mix(II)V"), point.match());
    }

    @Test
    void missingIndexUsesMixinsAutomaticModeAndFindsTheUniqueSameTypedArgument() {
        ArgPlan plan = plan(ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArg", "(Ljava/lang/String;)Ljava/lang/String;", ArgFixture.MODIFY_ARG, elements -> elements
                        .selectors("call()V")
                        .at("INVOKE", "Lcom/example/host/Sink;mix(Ljava/lang/String;I)V", 0))
                .build());

        ArgPoint point = assertInstanceOf(ArgResolveResult.Resolved.class,
                new ArgPointResolver().resolve(plan, objectHost())).points().get(0);

        assertEquals(0, point.argumentIndex().orElseThrow());
    }

    @Test
    void automaticModeRefusesWhenTwoArgumentsShareTheHandlerType() {
        ArgPlan plan = plan(mixin("(I)I", 0, elements -> { }));

        assertEquals(List.of(ArgRefusalCode.ARG_INDEX_AMBIGUOUS),
                resolveRefusals(plan, host()).stream().map(ArgRefusal::code).toList());
    }

    @Test
    void indexBeyondTheInvocationArgumentsIsRefused() {
        ArgPlan plan = plan(mixin("(I)I", 0, elements -> elements.index(2)));

        assertEquals(List.of(ArgRefusalCode.ARG_INDEX_OUT_OF_RANGE),
                resolveRefusals(plan, host()).stream().map(ArgRefusal::code).toList());
    }

    @Test
    void indexWithTheWrongHandlerTypeIsRefused() {
        ArgPlan plan = plan(mixin("(D)D", 0, elements -> elements.index(0)));

        List<ArgRefusal> refusals = resolveRefusals(plan, host());

        assertEquals(List.of(ArgRefusalCode.ARG_INDEX_TYPE_MISMATCH),
                refusals.stream().map(ArgRefusal::code).toList());
        assertTrue(refusals.get(0).reason().contains("index=0"), refusals.get(0).reason());
    }

    @Test
    void nonInvokeInjectionPointIsRefusedBecauseThereIsNoArgumentToRewrite() {
        List<ArgRefusal> refusals = parseRefusals(ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                        .selectors("call()V")
                        .at("HEAD")
                        .index(0))
                .build());

        assertEquals(List.of(ArgRefusalCode.AT_KIND_UNSUPPORTED),
                refusals.stream().map(ArgRefusal::code).toList());
        assertTrue(refusals.get(0).reason().contains("at=HEAD"), refusals.get(0).reason());
    }

    @Test
    void invocationWithoutArgumentsIsRefused() {
        ArgPlan plan = plan(ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                        .selectors("call()V")
                        .at("INVOKE", "Lcom/example/host/Sink;ping()V", 0)
                        .index(0))
                .build());

        byte[] pingHost = ArgFixture.host(HOST)
                .staticMethod("call", "()V", steps -> steps.invokeStatic(SINK, "ping", "()V").returnVoid())
                .build();

        assertEquals(List.of(ArgRefusalCode.INVOCATION_HAS_NO_ARGUMENTS),
                resolveRefusals(plan, pingHost).stream().map(ArgRefusal::code).toList());
    }

    /**
     * 裸名 target 是上游合法的成员选择器（{@code MemberInfo.parse} 在缺 {@code (} 与 {@code :} 时把描述符
     * 留成 {@code null}，{@code BeforeInvoke.java:170} 据此退到 permissive 二次搜索），因此这条声明缺席、
     * 同一类的其余声明照常承载，而不是把整类判成模组缺陷。
     */
    @Test
    void targetWithoutDescriptorIsAGapInsteadOfARefusal() {
        ArgParseResult result = new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                        .selectors("call()V")
                        .at("INVOKE", "mix")
                        .index(0))
                .build());

        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class, result);
        assertEquals(List.of(), accepted.plans());
        assertEquals(List.of(ArgGapCode.AT_TARGET_WITHOUT_DESCRIPTOR_UNSUPPORTED),
                accepted.gaps().stream().map(ArgGap::code).toList());
    }
}
