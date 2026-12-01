package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.inject.LedgerCodes;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@code @ModifyArgs} 的「定位到了、本层没实现」必须真的落成一条台账行。
 *
 * <p>存在的理由：这条降级是 2026-12-01 从 `[INTERNAL_DEFECT]` 断言改过来的（断言抛出会让整件事从统计里消失）。
 * 改完的形态是 `Status.LOCATED` + {@code ARG_TRANSFORM_UNIMPLEMENTED}，但**它只在内存里被返回、还是真的进了台账**，
 * 只有从台账这一侧读一遍才算证明。L5 给这个码做的缺口出口就挂在这条行上：行不出现，出口永远空转，
 * 报表里看起来有这个分类，实际一个都没分。
 *
 * <p>并且要同时断言「没当成已应用」：既不能出现在 {@code APPLIED} 里，也不能留下改写后的字节
 * （返回原字节会被下游当成"改过了"）。
 */
class ModifyArgsLedgerRowTest {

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

    private static byte[] mixin() {
        return ArgFixture.mixin(MIXIN)
                .targets(HOST)
                .handler("onArgs", "(" + ArgFixture.ARGS + ")V", ArgFixture.MODIFY_ARGS, elements -> elements
                        .selectors("call()V")
                        .at("INVOKE", "L" + SINK + ";mix(II)V", 0))
                .build();
    }

    @Test
    void locatedButUnimplementedModifyArgsLandsALedgerRow() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, mixin())),
                new InjectionEngine.Targets(Map.of(HOST.replace('.', '/'), host()), Map.of()));

        List<InjectionEngine.LedgerEntry> located = outcome.of(InjectionEngine.Status.LOCATED);
        assertTrue(
                located.stream().anyMatch(entry -> LedgerCodes.ARG_TRANSFORM_UNIMPLEMENTED.equals(entry.code())),
                "「定位到了、我们没实现」必须是台账里的一行，不是只在内存里传一下；实际台账：" + outcome.ledger());

        assertTrue(
                outcome.of(InjectionEngine.Status.APPLIED).isEmpty(),
                "没实现的东西不许记成已应用：" + outcome.of(InjectionEngine.Status.APPLIED));
        assertFalse(
                outcome.transformedClasses().containsKey(HOST.replace('.', '/')),
                "没有真正改写就不许交回字节，否则下游会把原字节当成\"改过了\"");
        assertEquals(
                "ModifyArgs",
                located.get(0).annotation(),
                "行上要能看出这条声明是哪一种注入，报表侧才核对得到它对应哪个真实注入点");
    }
}
