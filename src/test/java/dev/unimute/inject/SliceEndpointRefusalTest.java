package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Slice} 的安全边界：端点种类我们还没解释时，<b>整条计划必须拒绝</b>。
 *
 * <p>把"我们不认这个端点"当成"没有区间"，注入范围会从一段悄悄放大到整个方法——真实误伤里最难查的一种。
 * 这条用例在解析期与区间求值期两条路径上都要求同一个拒绝码，所以不管计划是注解读出来的还是程序构造的，
 * 都不会漏过去。
 */
class SliceEndpointRefusalTest {

    /** 与 {@link TransformFixtures#host} 合成的类名保持一致：字节里声明的名字才是类的事实。 */
    private static final String HOST_CLASS = "bench.Host";
    private static final String MIXIN_CLASS = "com.example.mixin.SliceMixin";

    private static InjectionEngine.Outcome run(String fromKind, String fromTarget, String toKind) {
        MixinFixture fixture = MixinFixture.of(MIXIN_CLASS)
                .targets(HOST_CLASS)
                .handler("onTick", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, MixinFixture.INJECT,
                        elements -> elements.selectors("tick()V").at("HEAD")
                                .slice(fromKind, fromTarget, toKind, null));
        return InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN_CLASS, fixture.build())),
                Map.of(HOST_CLASS.replace('.', '/'),
                        TransformFixtures.host("tick", "()V", TransformFixtures.EMPTY_VOID)));
    }

    @Test
    void storeEndpointIsRefusedWithItsOwnCodeInsteadOfWideningToTheWholeMethod() {
        InjectionEngine.Outcome outcome = run("STORE", null, "TAIL");

        assertTrue(outcome.transformedClasses().isEmpty(),
                "slice 端点不认时一条字节码都不许返回：" + outcome.transformedClasses().keySet());
        assertEquals(1, outcome.of(InjectionEngine.Status.SKIPPED).size(), outcome.ledger().toString());
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.SKIPPED).get(0);
        assertEquals("MIXIN_SLICE_FORM_UNIMPLEMENTED", entry.code());
        assertTrue(entry.detail().contains("STORE"), "理由必须点名是哪个端点、哪种 @At：" + entry.detail());
        assertTrue(outcome.complete(), "缺口是债不是失败：我们没实现这个端点，不该让制品变成未完成");
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).isEmpty());
    }

    @Test
    void recognizedEndpointStillLandsSoTheGuardIsNotOverRefusing() {
        InjectionEngine.Outcome outcome = run("HEAD", null, "TAIL");

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.APPLIED).get(0);
        assertTrue(entry.slice().contains("HEAD"), "落地的计划要带上求值过的区间：" + entry.slice());
        assertTrue(outcome.complete());
    }
}
