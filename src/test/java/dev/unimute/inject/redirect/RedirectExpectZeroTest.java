package dev.unimute.inject.redirect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.injectAt.HandlerLookup;
import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.injectAt.TransformRejection;
import dev.unimute.inject.injectAt.TransformRejectionCode;
import dev.unimute.inject.injectAt.TransformResult;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

/**
 * {@code @Redirect(expect = 0)} 的含义与实参族、注入点族一致：<b>恰好 0 处匹配</b>。
 *
 * <p>上游注解的 {@code expect} 缺省值是 {@code -1}（「没写」），所以 {@code 0} 是真实取值。改写期此前自己算
 * 一份判据、且写成 {@code expect > 0} 才判，等于把 {@code 0} 读回「没写」——同一个声明在解析期、改写期、
 * 落地闸三处各有一个结论。这一笔把这一处也接到 {@code CountRequirement}，两向各一条用例，唯一变量是
 * 「写没写 {@code expect}」，夹具同一份（宿主里三处 {@code RenderSystem.isOnRenderThread()}）。
 */
class RedirectExpectZeroTest {

    private static final String RUN = "run(Lcom/mojang/blaze3d/systems/RenderSystem;)Z";
    private static final String RENDER_SYSTEM = TransformFixtures.RENDER_SYSTEM;
    private static final String GATE_TARGET = TransformFixtures.RENDER_GATE;
    private static final String HANDLER = TransformFixtures.HANDLER;
    private static final String REDIRECT = "redirect(L" + RENDER_SYSTEM + ";)Z";

    /** 同一份夹具、同一落点；{@code expect} 是唯一变量。 */
    private static TransformResult apply(OptionalInt expect) {
        InjectionPlan base = TransformFixtures.redirectPlan(
                "run", "(L" + RENDER_SYSTEM + ";)Z", REDIRECT, AtKind.INVOKE, GATE_TARGET, null);
        InjectionPlan plan = new InjectionPlan(
                base.targetClass(), base.targetMethod(), base.declaredDescriptor(), base.kind(), base.handler(),
                base.at(), base.slice(), base.sourceRef(), base.cancellable(), base.selector(),
                base.declaredBy(), base.require(), expect, base.constant(), base.allow(), base.group(), base.locals());
        byte[] host = TransformFixtures.host("run", "(L" + RENDER_SYSTEM + ";)Z", TransformFixtures.renderGate(3));
        return RedirectTransform.apply(host, List.of(plan), handler());
    }

    @Test
    void expectZeroWithThreeMatchesIsRefused() {
        TransformResult result = apply(OptionalInt.of(0));

        TransformResult.Rejected rejected = assertInstanceOf(
                TransformResult.Rejected.class,
                result,
                "写了 expect = 0 就是要求此处一处都不许匹配，三处必须拒；实际: " + result);
        List<TransformRejection> rejections = rejected.rejections();
        assertEquals(TransformRejectionCode.REDIRECT_EXPECT_MISMATCH, rejections.get(0).code(),
                "拒绝码要指向「与 expect 断言不符」；实际: " + rejections);
        assertTrue(rejections.get(0).reason().contains("恰好 0 处"),
                "理由里要写出作者要求的处数：0；实际: " + rejections.get(0).reason());
    }

    @Test
    void noExpectOnTheSameFixtureIsTransformed() {
        TransformResult result = apply(OptionalInt.empty());

        TransformResult.Transformed transformed = assertInstanceOf(
                TransformResult.Transformed.class,
                result,
                "同一份输入，只有「写没写 expect」不同：没写就该照常改写；实际: " + result);
        assertEquals(3, transformed.sites().size(), "三处匹配都应落地；实际: " + transformed.sites());
    }

    private static HandlerLookup handler() {
        return TransformFixtures.handlers(TransformFixtures.handlerClass(HANDLER, REDIRECT));
    }
}
