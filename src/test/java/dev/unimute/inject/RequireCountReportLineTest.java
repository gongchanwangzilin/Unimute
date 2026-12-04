package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadReport;
import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 验收要看的那一行：计数不足的拒绝**在报告明细里**必须同时带着「要求几处」与「匹配到几处」。
 *
 * <p>为什么专门钉这条：判据写在台账的 detail 里还不够——报告不是台账的原文转发，它由
 * {@code InjectionDetails#reason} 重新拼（拼上「由谁声明 / 注入点 / 区间 / 落点」）。任何一次改动把 detail
 * 截断或换掉，台账仍然「有码」，而验收看的报告行里两个数不见了——那就等于没有这枚码。
 *
 * <p>这里断言的是 {@link LoadReport.Detail#reason()} 的**原文**，也就是启动摘要与报告打印的那一段。
 */
class RequireCountReportLineTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.RequireLineMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    @Test
    void theReportLineCarriesBothNumbers() {
        InjectionEngine.MixinSource source = new InjectionEngine.MixinSource(
                MIXIN,
                MixinFixture.of(MIXIN)
                        .targets(HOST)
                        .handler(
                                "onMix",
                                "(" + CALLBACK_INFO + ")V",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT,
                                elements -> elements
                                        .selectors("run()V")
                                        .at("INVOKE", SINK_CALL)
                                        .number("require", 2))
                        .build(),
                0);
        InjectionEngine.Targets targets = new InjectionEngine.Targets(
                Map.of(
                        HOST.replace('.', '/'),
                        TransformFixtures.host(
                                "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", 1))),
                Map.of());

        InjectionEngine.Outcome outcome = InjectionEngine.apply(List.of(source), targets);
        InjectionEngine.LedgerEntry offending = outcome.of(InjectionEngine.Status.REFUSED).stream()
                .filter(entry -> "MIXIN_REQUIRE_COUNT_UNMET".equals(entry.code()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("没有产 MIXIN_REQUIRE_COUNT_UNMET: " + outcome.ledger()));

        LoadReport.Detail detail = assertInstanceOf(
                LoadReport.Detail.class,
                InjectionDetails.of(offending),
                "台账行必须能进报告明细，否则验收那一行上根本看不到它");

        assertEquals(
                "CAPTURE_ME",
                detail.reason(),
                "这一条故意先红：把报告行的原文抄下来钉进去");
        assertTrue(detail.reason().contains("require=2"), "要求几处要在验收行里: " + detail.reason());
        assertTrue(detail.reason().contains("matched=1"), "实际匹配几处要在同一行里: " + detail.reason());
    }
}
