package dev.unimute.inject.redirect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.injectAt.TransformResult;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 非零匹配序号的落点，按<b>落点处的指令</b>逐条钉住。
 *
 * <p>存在的理由是一次真实的静默回归：{@code @Redirect} 的落点查找把「第几个匹配」与「第几条指令」
 * 混成一个整数，于是 {@code lookup} 拿到的是指令下标、写回时按另一个度量取位置，两处错开之后
 * <b>什么都不写而台账记 {@code APPLIED}</b>——静态检查绿、编译过、台账也说做了。看见它的唯一方式是
 * 把改写后的字节码反汇编出来逐条比对，所以这个用例断言的不是「调用次数大于 0」，而是<b>整段指令序列</b>。
 *
 * <p>样例方法的体是 {@code ALOAD 0; INVOKEVIRTUAL isOnRenderThread; POP} 重复三次，所以第二个匹配
 * 落在<b>第 4 条指令</b>（不是第 2 条），第一个匹配落在第 1 条、第三个落在第 7 条。这样「匹配序号」
 * 与「指令序号」在数值上必然不相等，两者被混成一个数时用例会直接红。
 */
class RedirectNonZeroMatchDumpTest {

    /** 描述符只写描述符——把方法名一起写进来会被 ASM 当成非法描述符。 */
    private static final String RUN_GATE_DESCRIPTOR = "(Lcom/mojang/blaze3d/systems/RenderSystem;)Z";
    private static final String RUN_GATE = "run" + RUN_GATE_DESCRIPTOR;
    private static final String RENDER_SYSTEM = TransformFixtures.RENDER_SYSTEM;
    private static final String HANDLER_DESCRIPTOR = "(L" + RENDER_SYSTEM + ";)Z";
    private static final String HANDLER_MEMBER = "redirect" + HANDLER_DESCRIPTOR;

    /** 三次 {@code isOnRenderThread()} 调用，把 {@code index} 那一次替换成处理器调用，其余原样留下。 */
    private static List<String> expectedSteps(int ordinal) {
        List<String> steps = new ArrayList<>();
        for (int index = 0; index < 3; index++) {
            steps.add(index == ordinal
                    ? "call " + TransformFixtures.HANDLER.replace('.', '/') + " redirect " + HANDLER_DESCRIPTOR
                    : "call " + RENDER_SYSTEM + " isOnRenderThread ()Z");
            steps.add("insn " + Opcodes.POP);
        }
        steps.add("insn " + Opcodes.ICONST_1);
        steps.add("insn " + Opcodes.IRETURN);
        return steps;
    }

    private static TransformResult.Transformed transformWith(int ordinal) {
        byte[] host = TransformFixtures.host("run", RUN_GATE_DESCRIPTOR, TransformFixtures.renderGate(3));
        TransformResult result = RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", RUN_GATE_DESCRIPTOR, HANDLER_MEMBER, AtKind.INVOKE, TransformFixtures.RENDER_GATE,
                        ordinal)),
                TransformFixtures.handlers(
                        TransformFixtures.handlerClass(TransformFixtures.HANDLER, HANDLER_MEMBER)));
        return assertInstanceOf(TransformResult.Transformed.class, result);
    }

    @Test
    void secondMatchLandsOnTheFourthInstructionAndNeighboursSurvive() {
        TransformResult.Transformed transformed = transformWith(1);

        assertEquals(expectedSteps(1), TransformFixtures.steps(transformed.bytes(), RUN_GATE));
        assertEquals(
                1,
                TransformFixtures.calls(
                        transformed.bytes(), RUN_GATE, TransformFixtures.HANDLER.replace('.', '/'), "redirect",
                        HANDLER_DESCRIPTOR));
        assertEquals(2, TransformFixtures.calls(transformed.bytes(), RUN_GATE, RENDER_SYSTEM, "isOnRenderThread", "()Z"));
    }

    @Test
    void thirdMatchLandsOnTheSeventhInstructionAndOrdinalIsNotOffByOne() {
        TransformResult.Transformed transformed = transformWith(2);

        assertEquals(expectedSteps(2), TransformFixtures.steps(transformed.bytes(), RUN_GATE));
        assertEquals(
                1,
                TransformFixtures.calls(
                        transformed.bytes(), RUN_GATE, TransformFixtures.HANDLER.replace('.', '/'), "redirect",
                        HANDLER_DESCRIPTOR));
    }
}
