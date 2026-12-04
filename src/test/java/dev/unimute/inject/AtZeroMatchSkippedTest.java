package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 「目标在、注入点零匹配」这一档必须记成**跳过并带码**，不许记成已落地。
 *
 * <p>上游 {@code require} 缺省 0 时这里 fail soft：不报错、这一处不注入。但 fail soft 的后果是
 * **玩家少了一处功能**，所以它必须出现在台账里、带自己的码，玩家在启动摘要里看得见「这一处我们没做、为什么」。
 * 记成 {@code APPLIED} 是声称做了一件没做的事——那比缺口贵，因为连账都是假的。
 *
 * <p>两条用例的唯一变量是宿主方法里同一条调用的出现次数：0 处 ⇒ 跳过并带码；1 处 ⇒ 落地。
 */
class AtZeroMatchSkippedTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.ZeroMatchMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    /** {@code @Inject(method = "run()V", at = @At("INVOKE", target = SINK_CALL))}，注解上不写 require。 */
    private static InjectionEngine.Outcome apply(int matches) {
        InjectionEngine.MixinSource mixin = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler(
                                "onMix",
                                "(" + CALLBACK_INFO + ")V",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT,
                                elements -> elements.selectors("run()V").at("INVOKE", SINK_CALL))
                        .build(),
                0);
        return InjectionEngine.apply(
                List.of(mixin),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host(
                                        "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", matches))),
                        Map.of()));
    }

    @Test
    void zeroMatchIsSkippedWithItsCodeAndNeverApplied() {
        InjectionEngine.Outcome outcome = apply(0);

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        assertEquals(
                "AT_TARGET_ABSENT_IN_METHOD",
                skipped.get(0).code(),
                "零匹配那一行必须带自己的码：没有码的跳过在报表里会落进「其它」，玩家看不出少了什么: "
                        + outcome.ledger());
        assertTrue(
                outcome.of(InjectionEngine.Status.APPLIED).isEmpty(),
                "零匹配绝不许记成已落地——那是声称做了一件没做的事: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), "require=0 时上游 fail soft，不许拒: "
                + outcome.ledger());
        assertTrue(
                skipped.get(0).detail().contains("一处都没匹配"),
                "跳过行要写清为什么: " + skipped.get(0).detail());
    }

    @Test
    void oneMatchIsApplied() {
        InjectionEngine.Outcome outcome = apply(1);

        assertTrue(outcome.of(InjectionEngine.Status.SKIPPED).isEmpty(), outcome.ledger().toString());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.complete(), "一处在原地落地时这一件是完整的");
    }
}
