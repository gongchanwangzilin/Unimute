package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code --strict} 下「形态合法而没承载」的声明必须升级成拒绝并停止，与 {@code InjectionRejection} 那一路同等对待。
 *
 * <p>判定标准一条：**同一份输入，默认模式产出「缺口 + 继续加载」，{@code --strict} 下产出「带码拒绝 + 停止」，
 * 两条路径的码一一对应**——严格档不换一套码，否则按码聚合时同一件事会变成两件事。
 *
 * <p>三条用例的唯一变量分别是「严格开关」与「下界是否 >= 1」：第三条钉住一件曾经搞混的事——
 * 严格模式**不再由 {@code defaultRequire >= 1} 推**。那个数说的是「这份配置要求至少几处匹配」，
 * 不是「不许有任何能力缺口」；同一个数被两个判据用掉，等于谁也不知道自己按哪条走。
 */
class StrictGapEscalationTest {

    private static final String HOST = TransformFixtures.HOST;
    private static final String MIXIN = "bench.StrictGapMixin";
    private static final String SINK = "bench/Sink";
    private static final String SINK_CALL = "Lbench/Sink;mix()V";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String DESC = "Lorg/spongepowered/asm/mixin/injection/Desc;";

    /**
     * 一个类里两条声明：{@code onDesc} 写了 {@code desc=@Desc("ping")}（我们没实现这一维 ⇒ 缺口），
     * {@code onPlain} 没写（照常落地）。
     */
    private static byte[] mixin() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor value = mixin.visitArray("value");
        value.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        value.visitEnd();
        mixin.visitEnd();
        handler(writer, "onDesc", true);
        handler(writer, "onPlain", false);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void handler(ClassWriter writer, String name, boolean withDesc) {
        MethodVisitor visitor = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, "(" + CALLBACK_INFO + ")V", null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        AnnotationVisitor inject = visitor.visitAnnotation(INJECT, true);
        AnnotationVisitor method = inject.visitArray("method");
        method.visit(null, "run()V");
        method.visitEnd();
        AnnotationVisitor at = inject.visitAnnotation("at", AT);
        at.visit("value", "INVOKE");
        at.visit("target", SINK_CALL);
        if (withDesc) {
            AnnotationVisitor desc = at.visitAnnotation("desc", DESC);
            desc.visit("value", "ping");
            desc.visitEnd();
        }
        at.visitEnd();
        inject.visitEnd();
        visitor.visitEnd();
    }

    private static InjectionEngine.Outcome apply(int defaultRequire, boolean strict) {
        InjectionEngine.MixinSource source =
                new InjectionEngine.MixinSource(MIXIN, mixin(), defaultRequire);
        return InjectionEngine.applyPerSource(
                List.of(source),
                new InjectionEngine.Targets(
                        Map.of(
                                HOST.replace('.', '/'),
                                TransformFixtures.host(
                                        "run", "()V", TransformFixtures.repeatedCalls(SINK, "mix", "()V", 1))),
                        Map.of()),
                strict);
    }

    @Test
    void defaultModeKeepsTheGapAndStillCarriesTheOtherDeclaration() {
        InjectionEngine.Outcome outcome = apply(0, false);

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        assertEquals(LedgerCodes.AT_ELEMENT_UNSUPPORTED, skipped.get(0).code());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "同一类的其余声明照常落地: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
        assertTrue(outcome.complete(), "默认模式带缺口继续加载");
    }

    @Test
    void strictModeTurnsTheSameGapIntoARejectionWithTheSameCode() {
        InjectionEngine.Outcome outcome = apply(0, true);

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), outcome.ledger().toString());
        assertEquals(LedgerCodes.AT_ELEMENT_UNSUPPORTED, refused.get(0).code(),
                "严格档不换码：与默认档那一行同一个码: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.SKIPPED).isEmpty(),
                "升级之后不许同时留一条跳过: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).isEmpty(),
                "--strict 下这一笔整类不承载: " + outcome.ledger());
        assertFalse(outcome.complete(), "拒绝必须让台账不完整");
    }

    @Test
    void aCountBoundAloneNoLongerImpliesStrictMode() {
        InjectionEngine.Outcome outcome = apply(1, false);

        assertEquals(1, outcome.of(InjectionEngine.Status.SKIPPED).size(),
                "defaultRequire=1 说的是「至少一处匹配」，不是「不许有缺口」: " + outcome.ledger());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(), outcome.ledger().toString());
    }
}
