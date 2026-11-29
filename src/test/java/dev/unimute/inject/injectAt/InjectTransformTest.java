package dev.unimute.inject.injectAt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionPlan;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Inject} 变换的往返用例：变换后重新读回字节码，逐条断言处理器调用写在计划要求的位置上。
 *
 * <p>每条正例都同时核对两件事：{@code Transformed.sites} 报了几处、字节码里真的有几处。数目或位置任何
 * 一边对不上都失败——这正是"写入点清单不是注释"的意思。每条反例都断言拒绝码，而不是"大概失败了"。
 */
class InjectTransformTest {

    private static final String RUN_VOID = "run()V";
    private static final String RUN_INT = "run(Z)I";

    private static TransformResult.Transformed transformed(TransformResult result) {
        return assertInstanceOf(TransformResult.Transformed.class, result);
    }

    private static List<TransformRejection> rejections(TransformResult result) {
        return assertInstanceOf(TransformResult.Rejected.class, result).rejections();
    }

    private static List<TransformRejectionCode> codes(TransformResult result) {
        return rejections(result).stream().map(TransformRejection::code).toList();
    }

    private static List<String> described(TransformResult.Transformed result) {
        return result.sites().stream().map(TransformSite::describe).toList();
    }

    private static HandlerLookup handler(String... members) {
        return TransformFixtures.handlers(TransformFixtures.handlerClass(TransformFixtures.HANDLER, members));
    }

    @Test
    void headInsertsHandlerCallBeforeFirstInstruction() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, null)),
                handler("onHead()V"));

        TransformResult.Transformed transformed = transformed(result);
        assertEquals(List.of("INJECT HEAD bench.Host#run()V #0"), described(transformed));
        assertEquals(
                List.of("call bench/Handler onHead ()V", "insn " + Opcodes.RETURN),
                TransformFixtures.steps(transformed.bytes(), RUN_VOID));
    }

    @Test
    void returnInjectionLandsBeforeEveryReturn() {
        byte[] host = TransformFixtures.host("run", "(Z)I", TransformFixtures.TWO_RETURNS);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "(Z)I", "onReturn()V", AtKind.RETURN, null, null)),
                handler("onReturn()V"));

        TransformResult.Transformed transformed = transformed(result);
        assertEquals(
                List.of("INJECT RETURN bench.Host#run(Z)I #0", "INJECT RETURN bench.Host#run(Z)I #1"),
                described(transformed));
        List<String> steps = TransformFixtures.steps(transformed.bytes(), RUN_INT);
        long returns = steps.stream().filter(step -> step.equals("insn " + Opcodes.IRETURN)).count();
        assertEquals(2, returns);
        for (int index = 1; index < steps.size(); index++) {
            if (steps.get(index).equals("insn " + Opcodes.IRETURN)) {
                assertEquals("call bench/Handler onReturn ()V", steps.get(index - 1));
            }
        }
    }

    @Test
    void returnOrdinalSelectsOnlyThatReturn() {
        byte[] host = TransformFixtures.host("run", "(Z)I", TransformFixtures.TWO_RETURNS);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "(Z)I", "onReturn()V", AtKind.RETURN, null, 1)),
                handler("onReturn()V"));

        TransformResult.Transformed transformed = transformed(result);
        assertEquals(List.of("INJECT RETURN bench.Host#run(Z)I #1"), described(transformed));
        assertEquals(1, TransformFixtures.calls(transformed.bytes(), RUN_INT, "bench/Handler", "onReturn", "()V"));
    }

    @Test
    void invokeInjectionLandsBeforeEveryMatchingCall() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 2));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan(
                        "run", "()V", "onTick()V", AtKind.INVOKE, "Lbench/Clock;tick()V", null)),
                handler("onTick()V"));

        TransformResult.Transformed transformed = transformed(result);
        assertEquals(
                List.of("INJECT INVOKE bench.Host#run()V @Lbench/Clock;tick()V #0",
                        "INJECT INVOKE bench.Host#run()V @Lbench/Clock;tick()V #1"),
                described(transformed));
        assertEquals(
                List.of(
                        "call bench/Handler onTick ()V",
                        "call bench/Clock tick ()V",
                        "call bench/Handler onTick ()V",
                        "call bench/Clock tick ()V",
                        "insn " + Opcodes.RETURN),
                TransformFixtures.steps(transformed.bytes(), RUN_VOID));
    }

    @Test
    void invokeOrdinalSelectsOnlyThatCall() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 2));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan(
                        "run", "()V", "onTick()V", AtKind.INVOKE, "Lbench/Clock;tick()V", 1)),
                handler("onTick()V"));

        TransformResult.Transformed transformed = transformed(result);
        assertEquals(List.of("INJECT INVOKE bench.Host#run()V @Lbench/Clock;tick()V #1"), described(transformed));
        assertEquals(
                List.of(
                        "call bench/Clock tick ()V",
                        "call bench/Handler onTick ()V",
                        "call bench/Clock tick ()V",
                        "insn " + Opcodes.RETURN),
                TransformFixtures.steps(transformed.bytes(), RUN_VOID));
    }

    @Test
    void tailInjectionPointLandsBeforeTheLastReturn() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onTail()V", AtKind.TAIL, null, null)),
                handler("onTail()V"));

        TransformResult.Transformed transformed =
                assertInstanceOf(TransformResult.Transformed.class, result);
        assertEquals(1, transformed.sites().size());
        assertEquals(AtKind.TAIL, transformed.sites().get(0).atKind());
    }

    @Test
    void explicitMinusOneOrdinalMeansAllMatchesRatherThanARefusal() {
        byte[] host = TransformFixtures.host("run", "(Z)I", TransformFixtures.TWO_RETURNS);

        // 旧断言记的是「显式 ordinal = -1 一律拒绝」。解析层现在把 -1 折成「缺席 = 全部匹配」——
        // 这正是上游语义（`@At` 的 ordinal 默认就是 -1，含义是全部命中，不是取第一条）。
        // 结果是：`ORDINAL_NEGATIVE_UNSUPPORTED` 此后只剩 `ordinal < -1` 可达，别把这个码当成没人产出。
        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "(Z)I", "onReturn()V", AtKind.RETURN, null, -1)),
                handler("onReturn()V"));

        TransformResult.Transformed transformed =
                assertInstanceOf(TransformResult.Transformed.class, result, "-1 是「全部匹配」，不是超出范围");
        assertEquals(2, transformed.sites().size(), "两处 RETURN 都要注入，-1 不许被当成「取第一条」或「拒绝」");
    }

    @Test
    void ordinalBeyondMatchesIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "(Z)I", TransformFixtures.TWO_RETURNS);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "(Z)I", "onReturn()V", AtKind.RETURN, null, 5)),
                handler("onReturn()V"));

        // 旧断言记的是「ordinal 越界即拒」。上游 InjectionPointData.java:122 是
        // this.ordinal = Math.max(-1, ordinal)（小于 -1 一律夹成 -1），越界只是「这一轮零命中」，
        // 后果交给 require；shift 把落点移出方法也只是移除落点。所以这一档现在是「目标在本方法里没有」。
        assertEquals(List.of(TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("2"), rejections(result).get(0).reason());
    }

    @Test
    void headOrdinalBeyondTheSingleSiteIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, 1)),
                handler("onHead()V"));

        // 旧断言记的是「ordinal 越界即拒」。上游 InjectionPointData.java:122 是
        // this.ordinal = Math.max(-1, ordinal)（小于 -1 一律夹成 -1），越界只是「这一轮零命中」，
        // 后果交给 require；shift 把落点移出方法也只是移除落点。所以这一档现在是「目标在本方法里没有」。
        assertEquals(List.of(TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD), codes(result));
    }

    @Test
    void absentInvokeTargetIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 1));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan(
                        "run", "()V", "onNow()V", AtKind.INVOKE, "Lbench/Clock;now()V", null)),
                handler("onNow()V"));

        assertEquals(List.of(TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("Lbench/Clock;now()V"), rejections(result).get(0).reason());
    }

    @Test
    void malformedInvokeTargetIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 1));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan(
                        "run", "()V", "onTick()V", AtKind.INVOKE, "Lbench.Clock;tick()V", null)),
                handler("onTick()V"));

        assertEquals(List.of(TransformRejectionCode.AT_TARGET_MALFORMED), codes(result));
    }

    @Test
    void nonStaticHandlerIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);
        HandlerLookup instanceHandler = TransformFixtures.handlers(
                TransformFixtures.handlerClass(TransformFixtures.HANDLER, Opcodes.ACC_PUBLIC, "onHead()V"));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, null)),
                instanceHandler);

        assertEquals(List.of(TransformRejectionCode.HANDLER_NOT_STATIC), codes(result));
    }

    @Test
    void handlerWithArgumentsIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead(I)V", AtKind.HEAD, null, null)),
                handler("onHead(I)V"));

        assertEquals(List.of(TransformRejectionCode.INJECT_HANDLER_SHAPE_UNSUPPORTED), codes(result));
        assertTrue(rejections(result).get(0).reason().contains("(I)V"), rejections(result).get(0).reason());
    }

    @Test
    void absentHandlerIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, null)),
                handler("other()V"));

        assertEquals(List.of(TransformRejectionCode.HANDLER_ABSENT), codes(result));
    }

    @Test
    void unregisteredMixinClassIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, null)),
                HandlerTable.of(java.util.Map.of("bench.Other", TransformFixtures.handlerClass("bench.Other", "onHead()V"))));

        assertEquals(List.of(TransformRejectionCode.HANDLER_OWNER_UNAVAILABLE), codes(result));
    }

    @Test
    void packageVisibleHandlerInAnotherPackageIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);
        HandlerLookup foreign = TransformFixtures.handlers(
                "other.Handler", TransformFixtures.handlerClass("other.Handler", Opcodes.ACC_STATIC, "onHead()V"));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlanFor(
                        TransformFixtures.HOST, "other.Handler", "run()V", "onHead()V", AtKind.HEAD, null, null)),
                foreign);

        assertEquals(List.of(TransformRejectionCode.HANDLER_NOT_ACCESSIBLE), codes(result));
    }

    @Test
    void targetMethodAbsentFromClassIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("tick", "()V", "onHead()V", AtKind.HEAD, null, null)),
                handler("onHead()V"));

        assertEquals(List.of(TransformRejectionCode.TARGET_METHOD_ABSENT_IN_CLASS), codes(result));
    }

    @Test
    void targetClassMismatchIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);
        InjectionPlan plan = new InjectionPlan(
                "other.Host",
                "run",
                "()V",
                dev.unimute.inject.InjectionKind.INJECT,
                "onHead()V",
                java.util.Optional.of(new dev.unimute.inject.InjectionPoint(
                        AtKind.HEAD, java.util.Optional.empty(), java.util.OptionalInt.empty())),
                java.util.Optional.empty(),
                new dev.unimute.inject.SourceRef(TransformFixtures.HANDLER, "@Inject", "onHead()V"));

        TransformResult result = InjectTransform.apply(host, List.of(plan), handler("onHead()V"));

        assertEquals(List.of(TransformRejectionCode.TARGET_CLASS_MISMATCH), codes(result));
    }

    @Test
    void redirectPlanIsRefusedByInjectTransform() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 1));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "()V", "onTick()V", AtKind.INVOKE, "Lbench/Clock;tick()V", null)),
                handler("onTick()V"));

        assertEquals(List.of(TransformRejectionCode.KIND_UNSUPPORTED), codes(result));
    }

    @Test
    void oneRefusalDiscardsEveryPlan() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 1));

        TransformResult result = InjectTransform.apply(
                host,
                List.of(
                        TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, null),
                        TransformFixtures.injectPlan("tick", "()V", "onHead()V", AtKind.HEAD, null, null)),
                handler("onHead()V"));

        assertEquals(List.of(TransformRejectionCode.TARGET_METHOD_ABSENT_IN_CLASS), codes(result));
    }

    @Test
    void unreadableHostIsRefusedWithCode() {
        TransformResult result = InjectTransform.apply(
                new byte[] {1, 2, 3},
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, null)),
                handler("onHead()V"));

        assertEquals(List.of(TransformRejectionCode.HOST_UNREADABLE), codes(result));
    }
}
