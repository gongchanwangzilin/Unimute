package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code @ModifyArgs} 没有「第几个实参」这一维。
 *
 * <p>上游 {@code ModifyArgs}（{@code ModifyArgs.java:57,84}）的元素只有 {@code method}/{@code at}/
 * {@code slice}/{@code remap}/{@code require}/{@code expect}/{@code allow}：它拿到的是整次调用的
 * {@code Args} 包装器，改哪个实参由处理器自己按 {@code get(i)} 决定。<b>没有 {@code index}</b>——
 * 那是 {@code @ModifyArg}（单实参）才有的元素。
 *
 * <p>所以这里两条判据：写了 {@code index} 必须带码拒绝（**不许当成 {@code @ModifyArg} 来解释**，
 * 那会把「改全部实参」悄悄缩成「改一个」）；不写 {@code index} 的 {@code @ModifyArgs} 必须照常成计划
 * （证明这条判据不是把所有 {@code @ModifyArgs} 一起拒掉）。
 */
class ModifyArgsIndexTest {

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

    private static byte[] mixin(Integer index) {
        return ArgFixture.mixin("com.example.mixin.RenderMixin")
                .targets(HOST)
                .handler("onArgs", "(" + ArgFixture.ARGS + ")V", ArgFixture.MODIFY_ARGS, elements -> {
                    elements.selectors("call()V")
                            .at("INVOKE", "Lcom/example/host/Sink;mix(II)V", 0);
                    if (index != null) {
                        elements.index(index);
                    }
                })
                .build();
    }

    @Test
    void indexElementIsRefusedBecauseModifyArgsHasNoArgumentDimension() {
        ArgParseResult result = new ArgInjectionParser().parse(mixin(0));

        List<ArgRefusal> refusals = assertInstanceOf(ArgParseResult.Rejected.class, result).refusals();
        assertEquals(List.of(ArgRefusalCode.ELEMENT_UNSUPPORTED),
                refusals.stream().map(ArgRefusal::code).toList(), refusals.toString());
        assertTrue(refusals.get(0).reason().contains("index"),
                "拒绝理由要指名是 index 元素：" + refusals.get(0).reason());
    }

    @Test
    void plainModifyArgsStillProducesAPlan() {
        ArgParseResult result = new ArgInjectionParser().parse(mixin(null));

        ArgPlan plan = assertInstanceOf(ArgParseResult.Accepted.class, result).plans().get(0);
        assertEquals(ArgKind.MODIFY_ARGS, plan.kind());
        assertTrue(plan.variableIndex().isEmpty(), "整次调用的计划不该带「第几个实参」");
    }
}
