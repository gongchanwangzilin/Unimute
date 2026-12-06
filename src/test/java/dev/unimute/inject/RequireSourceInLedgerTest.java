package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;

/**
 * 台账行必须同时写出「下界是多少、从哪来」：{@code require=N} 加 {@code source=…}。
 *
 * <p>只写数字时，读日志的人还得回头翻配置才知道该改模组还是改 mixin 配置；而这两件事的归属完全不同。
 * 三条用例的**唯一变量是下界的来源**，宿主与 Mixin 逐字相同：
 *
 * <ul>
 *   <li>注解上写 {@code require=2} ⇒ {@code source=ANNOTATION}（要改的是模组）；</li>
 *   <li>注解没写、配置 {@code defaultRequire=2} ⇒ {@code source=CONFIG(default=2)}（要改的是我们的配置）；</li>
 *   <li>配置 {@code defaultRequire=0} ⇒ 零匹配被宽容，那一行也写 {@code source=CONFIG(default=0)}。</li>
 * </ul>
 */
class RequireSourceInLedgerTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    /** {@code matches} 处调用；{@code annotationRequire} 为 {@code null} 时注解不写 require。 */
    private static InjectionEngine.Outcome apply(Integer annotationRequire, int defaultRequire, int matches) {
        String mixin = "bench.SourceMixin";
        InjectionEngine.MixinSource source = new InjectionEngine.MixinSource(
                mixin,
                MixinFixture.of(mixin)
                        .targets(HOST)
                        .handler(
                                "onMix",
                                "(" + CALLBACK_INFO + ")V",
                                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT,
                                elements -> {
                                    elements.selectors("run()V").at("INVOKE", SINK_CALL);
                                    if (annotationRequire != null) {
                                        elements.number("require", annotationRequire);
                                    }
                                })
                        .build(),
                defaultRequire);
        return InjectionEngine.applyPerSource(
                List.of(source),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host(
                                        "run", "()V",
                                        TransformFixtures.repeatedCalls(SINK, "mix", "()V", matches))),
                        Map.of()));
    }

    /**
     * 计数不足那一行的 detail。台账里同时还有一条 {@code INJECTION_CLASS_ROLLED_BACK}（已匹配却因同类另一条
     * 不满足要求而整类回退），两条都是 REFUSED，所以按码挑，不按条数挑。
     */
    private static String countRefusalDetail(InjectionEngine.Outcome outcome) {
        List<InjectionEngine.LedgerEntry> refusals = outcome.of(InjectionEngine.Status.REFUSED).stream()
                .filter(entry -> "MIXIN_REQUIRE_COUNT_UNMET".equals(entry.code()))
                .toList();
        assertEquals(1, refusals.size(), outcome.ledger().toString());
        return refusals.get(0).detail();
    }

    @Test
    void annotationRequireSaysItsBoundCameFromTheAnnotation() {
        String detail = countRefusalDetail(apply(2, 0, 1));

        assertTrue(detail.contains("require=2"), detail);
        assertTrue(detail.contains("matched=1"), detail);
        assertTrue(detail.contains("source=ANNOTATION"), "下界来自注解时要写明: " + detail);
    }

    @Test
    void configBoundSaysWhichConfigValueItCameFrom() {
        String detail = countRefusalDetail(apply(null, 2, 1));

        assertTrue(detail.contains("require=2"), detail);
        assertTrue(detail.contains("matched=1"), detail);
        assertTrue(detail.contains("source=CONFIG(default=2)"), "下界来自配置时要写明是哪一档: " + detail);
    }

    @Test
    void toleratedZeroMatchAlsoSaysWhereItsBoundCameFrom() {
        InjectionEngine.Outcome outcome = apply(null, 0, 0);

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        String detail = skipped.get(0).detail();
        assertTrue(detail.contains("require=0"), detail);
        assertTrue(detail.contains("source=CONFIG(default=0)"),
                "被宽容的零匹配也要写出下界来源，否则读者不知道这个 0 是配置写的还是缺省: " + detail);
    }
}
