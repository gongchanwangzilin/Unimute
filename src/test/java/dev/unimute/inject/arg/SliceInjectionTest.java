package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code @Slice} 的承载用例：同一个 {@code @At(INVOKE push, ordinal=0)} 在有 slice 与无 slice 时必须落到
 * 不同指令上——这正是"忽略 slice 会选错注入点"的最小证据。
 *
 * <p>宿主 {@code frame()V} 的指令序列（序号即 {@link ArgPoint#instructionIndex()}）：
 * <pre>
 * 0 iconst 9
 * 1 invokestatic Sink.push(I)V     ← 无 slice 时 ordinal=0 落在这里
 * 2 invokestatic Sink.mark()V      ← slice.from
 * 3 iconst 1
 * 4 invokestatic Sink.push(I)V     ← 有 slice 时 ordinal=0 落在这里
 * 5 return
 * </pre>
 */
class SliceInjectionTest {

    private static final String HOST = "com.example.host.RenderBridge";
    private static final String SINK = "com/example/host/Sink";
    private static final String PUSH = "Lcom/example/host/Sink;push(I)V";
    private static final String MARK = "Lcom/example/host/Sink;mark()V";

    private static byte[] host() {
        return ArgFixture.host(HOST)
                .staticMethod("frame", "()V", steps -> steps
                        .iconst(9)
                        .invokeStatic(SINK, "push", "(I)V")
                        .invokeStatic(SINK, "mark", "()V")
                        .iconst(1)
                        .invokeStatic(SINK, "push", "(I)V")
                        .returnVoid())
                .build();
    }

    private static byte[] mixin(java.util.function.Consumer<ArgFixture.Elements> slice) {
        return ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onPush", "(I)I", ArgFixture.MODIFY_ARG, elements -> {
                    elements.selectors("frame()V").at("INVOKE", PUSH, 0).index(0);
                    slice.accept(elements);
                })
                .build();
    }

    private static ArgPlan plan(byte[] mixinBytes) {
        ArgParseResult result = new ArgInjectionParser().parse(mixinBytes);
        return assertInstanceOf(ArgParseResult.Accepted.class, result).plans().get(0);
    }

    private static List<ArgPoint> points(ArgPlan plan) {
        ArgResolveResult result = new ArgPointResolver().resolve(plan, host());
        if (result instanceof ArgResolveResult.Refused refused) {
            org.junit.jupiter.api.Assertions.fail(refused.refusals().toString());
        }
        return assertInstanceOf(ArgResolveResult.Resolved.class, result).points();
    }

    private static List<ArgRefusal> parseRefusals(byte[] mixinBytes) {
        ArgParseResult result = new ArgInjectionParser().parse(mixinBytes);
        return assertInstanceOf(ArgParseResult.Rejected.class, result).refusals();
    }

    private static List<ArgRefusal> resolveRefusals(ArgPlan plan) {
        ArgResolveResult result = new ArgPointResolver().resolve(plan, host());
        return assertInstanceOf(ArgResolveResult.Refused.class, result).refusals();
    }

    @Test
    void sliceCarriesRangeAndMovesOrdinalZeroIntoTheMarkerRegion() {
        ArgPlan plan = plan(mixin(elements -> elements.sliceFrom("INVOKE", MARK)));

        assertEquals("slice[INVOKE com/example/host/Sink.mark()V .. TAIL]", plan.slice().describe());
        assertEquals(List.of(4), points(plan).stream().map(ArgPoint::instructionIndex).toList());
    }

    @Test
    void withoutSliceTheSameOrdinalSelectsTheFirstInvocationInTheWholeMethod() {
        ArgPlan plan = plan(mixin(elements -> { }));

        assertEquals(Slice.whole().describe(), plan.slice().describe());
        assertEquals(List.of(1), points(plan).stream().map(ArgPoint::instructionIndex).toList());
    }

    @Test
    void unknownSliceEndpointKindIsRejectedInsteadOfWideningTheSearch() {
        List<ArgRefusal> refusals = parseRefusals(mixin(elements -> elements.sliceFrom("CONSTANT", null)));

        assertEquals(List.of(ArgRefusalCode.AT_KIND_UNKNOWN), refusals.stream().map(ArgRefusal::code).toList());
        assertTrue(refusals.get(0).reason().contains("slice.from"), refusals.get(0).reason());
        assertTrue(refusals.get(0).reason().contains("CONSTANT"), refusals.get(0).reason());
    }

    @Test
    void sliceEndpointThatMatchesNothingIsRefusedNotDegenerated() {
        ArgPlan plan = plan(mixin(elements ->
                elements.sliceFrom("INVOKE", "Lcom/example/host/Sink;missing()V")));

        List<ArgRefusal> refusals = resolveRefusals(plan);

        assertEquals(List.of(ArgRefusalCode.SLICE_ENDPOINT_UNMATCHED),
                refusals.stream().map(ArgRefusal::code).toList());
        assertTrue(refusals.get(0).reason().contains("slice.from"), refusals.get(0).reason());
    }

    @Test
    void sliceWithToBeforeFromIsRejectedAsNegativeRange() {
        ArgPlan plan = plan(mixin(elements -> elements.slice("RETURN", null, "HEAD", null)));

        List<ArgRefusal> refusals = resolveRefusals(plan);

        assertEquals(List.of(ArgRefusalCode.SLICE_REVERSED), refusals.stream().map(ArgRefusal::code).toList());
    }

    @Test
    void sliceAllSpecifierIsRejectedBecauseEndpointsMustConvergeToOneInstruction() {
        List<ArgRefusal> refusals = parseRefusals(mixin(elements -> elements.sliceFrom("INVOKE:ALL", MARK)));

        assertEquals(List.of(ArgRefusalCode.SLICE_SPECIFIER_UNSUPPORTED),
                refusals.stream().map(ArgRefusal::code).toList());
    }
}
