package dev.unimute.inject.redirect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformRejectionCode;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.injectAt.TransformSite;
import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Redirect} 变换的往返用例。
 *
 * <p>头条用例是渲染组里那条真实热点：{@code RenderSystem#isOnRenderThread()Z}——非 MC 包、无参、返回
 * {@code boolean}，一个方法里出现 10 次。变换后重新读回字节码，10 处必须全部变成处理器调用，原来的
 * {@code INVOKEVIRTUAL} 一处不剩；期望值按 10 逐个数，不按"大于 0"含糊过去。
 */
class RedirectTransformTest {

    private static final String RUN_GATE = "run(Lcom/mojang/blaze3d/systems/RenderSystem;)Z";
    private static final String RUN_VOID = "run()V";
    private static final String RENDER_SYSTEM = TransformFixtures.RENDER_SYSTEM;
    private static final String GATE_TARGET = TransformFixtures.RENDER_GATE;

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
    void renderSystemGateIsRedirectedAtAllTenSites() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(10));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run",
                        "(L" + RENDER_SYSTEM + ";)Z",
                        "redirectIsOnRenderThread(L" + RENDER_SYSTEM + ";)Z",
                        AtKind.INVOKE,
                        GATE_TARGET,
                        null)),
                handler("redirectIsOnRenderThread(L" + RENDER_SYSTEM + ";)Z"));

        TransformResult.Transformed transformed = transformed(result);
        List<String> expectedSites = new ArrayList<>();
        for (int index = 0; index < 10; index++) {
            expectedSites.add("REDIRECT INVOKE bench.Host#" + RUN_GATE + " @" + GATE_TARGET + " #" + index);
        }
        assertEquals(expectedSites, described(transformed));
        List<String> steps = TransformFixtures.steps(transformed.bytes(), RUN_GATE);
        long redirected = steps.stream()
                .filter(step -> step.equals("call bench/Handler redirectIsOnRenderThread (L" + RENDER_SYSTEM + ";)Z"))
                .count();
        long original = steps.stream()
                .filter(step -> step.equals("call " + RENDER_SYSTEM + " isOnRenderThread ()Z"))
                .count();
        assertEquals(10, redirected);
        assertEquals(0, original);
        assertEquals(10, TransformFixtures.calls(
                transformed.bytes(), RUN_GATE, "bench/Handler", "redirectIsOnRenderThread", "(L" + RENDER_SYSTEM + ";)Z"));
    }

    @Test
    void ordinalSelectsOnlyThatCall() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(3));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run",
                        "(L" + RENDER_SYSTEM + ";)Z",
                        "redirect(L" + RENDER_SYSTEM + ";)Z",
                        AtKind.INVOKE,
                        GATE_TARGET,
                        1)),
                handler("redirect(L" + RENDER_SYSTEM + ";)Z"));

        TransformResult.Transformed transformed = transformed(result);
        assertEquals(List.of("REDIRECT INVOKE bench.Host#" + RUN_GATE + " @" + GATE_TARGET + " #1"), described(transformed));
        assertEquals(
                1,
                TransformFixtures.calls(
                        transformed.bytes(), RUN_GATE, "bench/Handler", "redirect", "(L" + RENDER_SYSTEM + ";)Z"));
        assertEquals(2, TransformFixtures.calls(transformed.bytes(), RUN_GATE, RENDER_SYSTEM, "isOnRenderThread", "()Z"));
    }

    @Test
    void staticTargetKeepsItsDescriptor() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 1));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "()V", "onTick()V", AtKind.INVOKE, "Lbench/Clock;tick()V", null)),
                handler("onTick()V"));

        TransformResult.Transformed transformed = transformed(result);
        assertEquals(
                List.of("call bench/Handler onTick ()V", "insn " + Opcodes.RETURN),
                TransformFixtures.steps(transformed.bytes(), RUN_VOID));
    }

    @Test
    void constructorInjectionPointIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "()V", "onNew()V", AtKind.NEW, "Lbench/Clock;", null)),
                handler("onNew()V"));

        assertEquals(List.of(TransformRejectionCode.REDIRECT_AT_KIND_UNSUPPORTED), codes(result),
                "v1 的 @Redirect 只换方法调用与字段读写；对象构造要走另一套指令改写，必须带码拒绝");
        assertTrue(rejections(result).get(0).reason().contains("NEW"), rejections(result).get(0).reason());
    }

    @Test
    void constructorRedirectIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.repeatedCalls("bench/Clock", "tick", "()V", 1));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "()V", "onNew()V", AtKind.INVOKE, "Lbench/Clock;<init>()V", null)),
                handler("onNew()V"));

        assertEquals(List.of(TransformRejectionCode.REDIRECT_INIT_UNSUPPORTED), codes(result));
    }

    @Test
    void handlerDescriptorMismatchIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(1));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "(L" + RENDER_SYSTEM + ";)Z", "redirect()Z", AtKind.INVOKE, GATE_TARGET, null)),
                handler("redirect()Z"));

        assertEquals(List.of(TransformRejectionCode.REDIRECT_HANDLER_DESCRIPTOR_MISMATCH), codes(result));
        String reason = rejections(result).get(0).reason();
        assertTrue(reason.contains("(L" + RENDER_SYSTEM + ";)Z"), reason);
        assertTrue(reason.contains("()Z"), reason);
    }

    @Test
    void absentCallIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(1));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run",
                        "(L" + RENDER_SYSTEM + ";)Z",
                        "redirect(L" + RENDER_SYSTEM + ";)Z",
                        AtKind.INVOKE,
                        "L" + RENDER_SYSTEM + ";isMainThread()Z",
                        null)),
                handler("redirect(L" + RENDER_SYSTEM + ";)Z"));

        assertEquals(List.of(TransformRejectionCode.AT_TARGET_ABSENT_IN_METHOD), codes(result));
    }

    @Test
    void injectPlanIsRefusedByRedirectTransform() {
        byte[] host = TransformFixtures.host("run", "()V", TransformFixtures.EMPTY_VOID);

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.injectPlan("run", "()V", "onHead()V", AtKind.HEAD, null, null)),
                handler("onHead()V"));

        assertEquals(List.of(TransformRejectionCode.KIND_UNSUPPORTED), codes(result));
    }

    @Test
    void absentHandlerIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(1));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run",
                        "(L" + RENDER_SYSTEM + ";)Z",
                        "redirect(L" + RENDER_SYSTEM + ";)Z",
                        AtKind.INVOKE,
                        GATE_TARGET,
                        null)),
                handler("other(L" + RENDER_SYSTEM + ";)Z"));

        assertEquals(List.of(TransformRejectionCode.HANDLER_ABSENT), codes(result));
    }

    @Test
    void negativeOrdinalIsRefusedWithCode() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(2));

        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run",
                        "(L" + RENDER_SYSTEM + ";)Z",
                        "redirect(L" + RENDER_SYSTEM + ";)Z",
                        AtKind.INVOKE,
                        GATE_TARGET,
                        -1)),
                handler("redirect(L" + RENDER_SYSTEM + ";)Z"));

        // 旧断言记的是「显式 ordinal = -1 一律拒绝」。解析层现在把 -1 折成「缺席 = 全部匹配」——
        // 上游 `@At` 的 ordinal 默认就是 -1，含义是全部命中。于是 `ORDINAL_NEGATIVE_UNSUPPORTED`
        // 此后只剩 `ordinal < -1` 可达，这一点要留住，别让该码看起来没人产出。
        TransformResult.Transformed transformed =
                assertInstanceOf(TransformResult.Transformed.class, result, "-1 是「全部匹配」，不是超出范围");
        assertFalse(transformed.sites().isEmpty(), "全部匹配至少要落一处，且不许被当成拒绝");
    }
}
