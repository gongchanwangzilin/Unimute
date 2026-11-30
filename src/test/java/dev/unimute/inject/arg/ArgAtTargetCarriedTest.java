package dev.unimute.inject.arg;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code @At.target} 带 owner 与描述符时，它必须是<b>注入点</b>，不能顶掉承载方法。
 *
 * <p>上游语义：{@code @ModifyArg(method = "call()V", at = @At(value = "INVOKE", target = "Sink.mix()V"))}
 * 里注入发生在宿主方法 {@code call} 内部，被改的是那次 {@code mix} 调用传过去的那一格实参。
 * 所以计划的 {@code targetMethod} 是 {@code call}，而 {@code Sink.mix()V} 必须完整留在
 * {@link ArgPlan#at()} 的 {@code target} 里——**丢了它，计划即使「断言通过」也注入不了**。
 *
 * <p>本用例只钉这一件事，且用新文件承载：既有 {@code ArgSelectorGapTest} 里那条把
 * {@code targetMethod} 期望成 {@code mix} 的断言由 主 在同一批里改，层线程不动既有文件。
 */
class ArgAtTargetCarriedTest {

    private static final String HOST = "net.minecraft.class_1657";

    @Test
    void dottedAtTargetStaysInThePlanWhileTheHostMethodKeepsItsPlace() {
        ArgParseResult.Accepted accepted = assertInstanceOf(ArgParseResult.Accepted.class,
                new ArgInjectionParser().parse(ArgFixture.mixin("com.example.mixin.DottedExactCarryMixin")
                        .targets(HOST)
                        .handler("onDottedExact", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                                .selectors("call()V")
                                .at("INVOKE", "Sink.mix()V")
                                .index(0))
                        .build()));

        assertEquals(1, accepted.plans().size(), accepted.plans().toString());
        ArgPlan plan = accepted.plans().get(0);
        assertEquals("call", plan.targetMethod(), "承载注入的是宿主方法，不是被调用的那一格");
        assertEquals("()V", plan.targetDescriptor());

        assertEquals(dev.unimute.inject.AtKind.INVOKE, plan.at().kind());
        assertTrue(plan.at().target().isPresent(), "注入点被丢掉了：" + plan.at().describe());
        MemberRef atTarget = plan.at().target().orElseThrow();
        assertEquals("mix", atTarget.name().orElseThrow());
        assertEquals("()V", atTarget.descriptor());
        assertTrue(atTarget.owner().isPresent(), "owner 也被丢掉了：" + atTarget.describe());
    }
}
