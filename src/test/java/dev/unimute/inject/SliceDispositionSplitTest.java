package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * {@code @Slice} 两档的<b>处置</b>分界：唯一变量是「端点能不能解析到一条确定的指令」。
 *
 * <p>主导者 2026-12-01 裁定的切法是按我们怎么处置，不按谁产出：
 *
 * <ul>
 *   <li>端点的种类合法、只是我们没把它做成区间边界 ⇒ {@code MIXIN_SLICE_FORM_UNIMPLEMENTED}，
 *       我们的债：整类收成 {@code Accepted}，那几条拒绝整条进台账，模组其余部分照常加载；</li>
 *   <li>端点写不成立（拿不到一条确定的指令）⇒ 具体拒绝码，整件 {@code Rejected}。</li>
 * </ul>
 *
 * <p><b>为什么两条必须成对</b>：只做前者的实现，会把「模组写坏了」也放行；只做后者的实现（今天之前的口径），
 * 会把我们的欠账记成模组缺陷。两条用例的唯一变量就是那个分界条件——端点种类是不是我们实现过的边界。
 */
class SliceDispositionSplitTest {

    private static final String HOST = "net.minecraft.client.MinecraftClient";
    private static final String INVOKE_TICK = "Lnet/minecraft/client/MinecraftClient;tick()V";

    private static final TargetMethodInventory INVENTORY =
            TargetMethodInventory.of(Map.of(HOST, Set.of("tick()V")));

    private static InjectionPlanResult parse(String fromKind) {
        return new InjectionPlanParser().parse(MixinFixture.of("com.example.mixin.TickMixin")
                .targets(HOST)
                .handler("onTick", "()V", MixinFixture.INJECT, elements -> elements
                        .selectors("tick()V")
                        .at("INVOKE", INVOKE_TICK)
                        .slice(fromKind, null, "TAIL", null))
                .build(), INVENTORY);
    }

    @Test
    void endpointKindWeDidNotImplementIsAGapAndTheClassStillParses() {
        InjectionPlanResult result = parse("STORE");

        InjectionPlanResult.Accepted accepted = assertInstanceOf(InjectionPlanResult.Accepted.class, result,
                "STORE 是上游合法的端点种类，我们不实现它是我们的债，不是模组写坏：" + result);
        assertTrue(accepted.plans().isEmpty(), "这一条声明没有被承载，就不许凭空造出计划");
        // 台账必须能读回「这条为什么没做」：Accepted 侧也要逐条列出拒绝，不能只留一个计数。
        assertEquals(List.of(InjectionRejectionCode.MIXIN_SLICE_FORM_UNIMPLEMENTED),
                accepted.rejections().stream().map(InjectionRejection::code).toList(),
                accepted.rejections().toString());
        assertTrue(accepted.rejections().get(0).reason().contains("STORE"),
                "理由要点名是哪个端点：" + accepted.rejections().get(0).reason());
    }

    @Test
    void endpointThatCannotBeOneInstructionStillRejectsTheWholeClass() {
        InjectionPlanResult result = parse("CONSTANT");

        InjectionPlanResult.Rejected rejected = assertInstanceOf(InjectionPlanResult.Rejected.class, result,
                "CONSTANT 端点没有判别式，端点落不到一条确定的指令上——这是声明不成立，不是我们的债：" + result);
        assertEquals(List.of(InjectionRejectionCode.AT_CONSTANT_DISCRIMINATOR_MISSING),
                rejected.rejections().stream().map(InjectionRejection::code).toList(),
                rejected.rejections().toString());
    }
}
