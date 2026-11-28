package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code @ModifyArgs} 的落地用例：标准 {@code void(Args)} 处理器落成"整次调用的全部实参"计划；
 * 别的处理器形状必须拒绝——把 {@code ([Ljava/lang/Object;)V} 猜成 Args 回调会让运行期拿到错的包装器。
 */
class ModifyArgsTest {

    private static final String HOST = "com.example.host.RenderBridge";
    private static final String SINK = "com/example/host/Sink";

    private static byte[] host() {
        return ArgFixture.host(HOST)
                .staticMethod("call", "()V", steps -> steps
                        .iconst(1)
                        .iconst(2)
                        .invokeStatic(SINK, "mix", "(II)V")
                        .returnVoid())
                .build();
    }

    private static byte[] mixin(String handlerDescriptor) {
        return ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArgs", handlerDescriptor, ArgFixture.MODIFY_ARGS, elements -> elements
                        .selectors("call()V")
                        .at("INVOKE", "Lcom/example/host/Sink;mix(II)V", 0))
                .build();
    }

    @Test
    void standardArgsHandlerResolvesTheWholeInvocation() {
        ArgParseResult parsed = new ArgInjectionParser().parse(mixin("(" + ArgFixture.ARGS + ")V"));
        ArgPlan plan = assertInstanceOf(ArgParseResult.Accepted.class, parsed).plans().get(0);

        assertEquals(ArgKind.MODIFY_ARGS, plan.kind());
        assertEquals("ModifyArgs", plan.annotation());

        ArgPoint point = assertInstanceOf(ArgResolveResult.Resolved.class,
                new ArgPointResolver().resolve(plan, host())).points().get(0);

        assertEquals(2, point.instructionIndex());
        assertTrue(point.argumentIndex().isEmpty(), "整次调用的全部实参没有单实参序号");
    }

    @Test
    void nonArgsHandlerShapeIsRefusedWithTheExpectedDescriptorInTheReason() {
        ArgParseResult parsed = new ArgInjectionParser().parse(mixin("([Ljava/lang/Object;)V"));
        ArgPlan plan = assertInstanceOf(ArgParseResult.Accepted.class, parsed).plans().get(0);

        List<ArgRefusal> refusals = assertInstanceOf(ArgResolveResult.Refused.class,
                new ArgPointResolver().resolve(plan, host())).refusals();

        assertEquals(List.of(ArgRefusalCode.HANDLER_SHAPE_UNSUPPORTED),
                refusals.stream().map(ArgRefusal::code).toList());
        assertTrue(refusals.get(0).reason().contains("[Ljava/lang/Object;)V"), refusals.get(0).reason());
        assertTrue(refusals.get(0).reason().contains("Args"), refusals.get(0).reason());
    }
}
