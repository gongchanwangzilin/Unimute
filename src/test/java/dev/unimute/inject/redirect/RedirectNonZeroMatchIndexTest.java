package dev.unimute.inject.redirect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.injectAt.TransformResult;
import dev.unimute.inject.injectAt.TransformSite;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 验收级回归：<b>{@code @Redirect} 的落点不是第 0 个匹配时，字节码里必须真的有对处理器的调用</b>。
 *
 * <p>事故形态：站点记的「第几个匹配」被写入器当成「方法里第几条指令」去比。落点不是第 0 条时查不到
 * → 原样透传、一条指令都不写，<b>而台账记 {@code APPLIED}</b>。{@code staticCheck} 绿、编译过、
 * 只测第 0 条的用例也绿，全都看不见它。
 *
 * <p>所以断言一律落在字节码上，而且只用 {@code matchIndex != 0} 的落点：只测第 0 条正好躲开这个 bug，
 * 那是它唯一的逃逸路径。
 */
class RedirectNonZeroMatchIndexTest {

    private static final String RUN = "run(Lcom/mojang/blaze3d/systems/RenderSystem;)Z";
    private static final String RENDER_SYSTEM = TransformFixtures.RENDER_SYSTEM;
    private static final String GATE_TARGET = TransformFixtures.RENDER_GATE;
    private static final String HANDLER = TransformFixtures.HANDLER;
    /** 字节码里的 owner 是内部名；台账/夹具里是点分名，两者不许混用（混用会数到 0 次）。 */
    private static final String HANDLER_INTERNAL = HANDLER.replace('.', '/');
    private static final String REDIRECT = "redirect(L" + RENDER_SYSTEM + ";)Z";
    /** 处理器描述符；`calls` 要把名字与描述符分开传，别把 `name+descriptor` 当成描述符塞进去。 */
    private static final String REDIRECT_DESCRIPTOR = "(L" + RENDER_SYSTEM + ";)Z";

    @Test
    void redirectAtTheSecondMatchActuallyCallsTheHandler() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(3));

        TransformResult.Transformed transformed = assertInstanceOf(
                TransformResult.Transformed.class,
                RedirectTransform.apply(host, List.of(plan(1)), handler()),
                "落点 #1 必须被改写成字节码，而不是原样透传");

        List<String> sites = transformed.sites().stream().map(TransformSite::describe).toList();
        assertEquals(1, sites.size(), "只改这一处，实际: " + sites);
        assertTrue(sites.get(0).contains("#1"), "台账必须记下选中的是第 1 个匹配，实际: " + sites);

        assertEquals(
                1,
                TransformFixtures.calls(transformed.bytes(), RUN, HANDLER_INTERNAL, "redirect", REDIRECT_DESCRIPTOR),
                "字节码里必须有对处理器的调用——台账说 APPLIED 而字节码没写，就是这个 bug 的原形");
        assertEquals(
                2,
                TransformFixtures.calls(transformed.bytes(), RUN, RENDER_SYSTEM, "isOnRenderThread", "()Z"),
                "其余两处原调用必须保留");
    }

    @Test
    void matchIndexCountsMatchesNotInstructions() {
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(3));

        // 同一份字节码上打两处：#1 与 #2。三处调用里应有 2 处被换掉、1 处留下。
        // 若 matchIndex 被当成指令下标，#2 一定落空（第三个匹配的指令下标远大于 2）。
        TransformResult.Transformed transformed = assertInstanceOf(
                TransformResult.Transformed.class,
                RedirectTransform.apply(host, List.of(plan(1), plan(2)), handler()),
                "两个非零落点都必须落地");

        assertEquals(2, transformed.sites().size(), "两处都要记进台账");
        assertEquals(
                2,
                TransformFixtures.calls(transformed.bytes(), RUN, HANDLER_INTERNAL, "redirect", REDIRECT_DESCRIPTOR),
                "两处都得真的写出处理器调用");
        assertEquals(
                1,
                TransformFixtures.calls(transformed.bytes(), RUN, RENDER_SYSTEM, "isOnRenderThread", "()Z"),
                "只剩第 0 个匹配是原调用");
    }

    private static InjectionPlan plan(int matchIndex) {
        return TransformFixtures.redirectPlan(
                "run", "(L" + RENDER_SYSTEM + ";)Z", REDIRECT, AtKind.INVOKE, GATE_TARGET, matchIndex);
    }

    private static HandlerLookup handler() {
        return TransformFixtures.handlers(TransformFixtures.handlerClass(HANDLER, REDIRECT));
    }
}
