package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.InjectionEngine;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code @ModifyArg} 的<b>落地</b>：解析出计划只是一半，字节要真的写得出来、还能过校验器。
 *
 * <p>存在的理由是一次真实的缺口：`ModifyArgTest` 覆盖了 index 选择器的解析与定位，但那条路只回答
 * 「该改第几个实参」，从不写字节。于是「按 index 改写会产出一份过不了校验器的类」这件事，
 * 只要没人走过整条装配路径就一直不可见——症状是一行 `INJECT_OUTPUT_BYTECODE_INVALID`，
 * 而读的人拿不到是哪条指令坏掉的。
 *
 * <p>两条用例的唯一变量是<b>被改的那个实参在栈上的位置</b>：index=0（非栈顶）与 index=1（栈顶）。
 * 只做其中一条时，另一种位置写坏了也不会红。
 */
class ModifyArgAppliedShapeTest {

    private static final String HOST = "com.example.host.RenderBridge";
    private static final String MIXIN = "com.example.mixin.RenderMixin";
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

    private static byte[] mixin(int index) {
        return ArgFixture.mixin(MIXIN)
                .targets(HOST)
                .handler("onArg", "(I)I", ArgFixture.MODIFY_ARG, elements -> elements
                        .selectors("call()V")
                        .at("INVOKE", "L" + SINK + ";mix(II)V", 0)
                        .index(index))
                .build();
    }

    @Test
    void rewritingTheFirstOfTwoArgumentsLeavesVerifiableBytes() {
        assertRewritten(0);
    }

    @Test
    void rewritingTheLastOfTwoArgumentsLeavesVerifiableBytes() {
        assertRewritten(1);
    }

    private static void assertRewritten(int index) {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, mixin(index))),
                new InjectionEngine.Targets(Map.of(HOST.replace('.', '/'), host()), Map.of()));

        String ledger = outcome.ledger().toString();
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "index=" + index + " 的显式实参改写必须真的落地；台账：" + ledger);
        assertTrue(outcome.transformedClasses().containsKey(HOST.replace('.', '/')),
                "落地了就必须交回改写后的字节；台账：" + ledger);
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "没有理由拒绝一条能落地的改写；台账：" + ledger);
    }
}
