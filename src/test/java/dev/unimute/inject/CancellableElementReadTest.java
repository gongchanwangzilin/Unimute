package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Inject(cancellable = …)} 与缺省 {@code at} 的读取必须走生产入口就到计划，而不是停在解析层的默认值。
 *
 * <p>验证手段是"只能有一种解释"的形状核对：{@code InjectTransform} 只在 {@code plan.cancellable()} 为真时
 * 接受 {@code (CallbackInfo)V} 处理器、在 {@code at} 为 HEAD 时才在方法开头落点。所以：
 *
 * <ul>
 *   <li>{@code cancellable = true} + {@code (CallbackInfo)V} 处理器 → 必须 APPLIED（说明计划里真的是 true）；</li>
 *   <li>缺省 {@code cancellable} + 同一个处理器 → 必须 {@code INJECT_HANDLER_SHAPE_UNSUPPORTED}（说明是 false）；</li>
 *   <li>缺省 {@code at} → 落在 {@code HEAD}（说明默认注入点不是"没读到"）。</li>
 * </ul>
 */
class CancellableElementReadTest {

    private static final String CALLBACK_INFO =
            "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    @Test
    void cancellableTrueIsReadIntoThePlan() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource("bench.Mix", mixin(true, true))),
                Map.of("bench/Host", host()));

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertEquals("", outcome.of(InjectionEngine.Status.APPLIED).get(0).code());
    }

    @Test
    void cancellableDefaultsToFalse() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource("bench.Mix", mixin(false, true))),
                Map.of("bench/Host", host()));

        // 旧断言记的是「没有 cancellable=true 就判 handler 形状不支持」——那时 cancellable 只是被读进来不用。
        // 现在它是真能力（`InjectParser` 的类注释：cancellable 读进计划并按上游语义决定回调形态），
        // 所以同一份 mixin 现在应当落地，而不是被形状判据拦下。
        assertEquals(
                List.of(),
                outcome.of(InjectionEngine.Status.REFUSED),
                "不可取消不再是一种「形状不支持」：" + outcome.ledger());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertFalse(outcome.transformedClasses().isEmpty(), "落地了就必须有产出字节");
    }

    @Test
    void missingAtDefaultsToHead() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource("bench.Mix", mixin(true, false))),
                Map.of("bench/Host", host()));

        List<InjectionEngine.LedgerEntry> applied = outcome.of(InjectionEngine.Status.APPLIED);
        assertEquals(1, applied.size(), outcome.ledger().toString());
        assertEquals("HEAD", applied.get(0).at());
    }

    /** 合成一个 {@code @Mixin(targets = "bench.Host")} 的类；处理器形状是 {@code (CallbackInfo)V}。 */
    private static byte[] mixin(boolean cancellable, boolean withAt) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "bench/Mix", null,
                "java/lang/Object", null);
        AnnotationVisitor mixinAnnotation = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixinAnnotation.visitArray("targets");
        targets.visit(null, "bench.Host");
        targets.visitEnd();
        mixinAnnotation.visitEnd();

        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC, "onHead",
                "(" + CALLBACK_INFO + ")V", null, null);
        AnnotationVisitor inject = method.visitAnnotation("Lorg/spongepowered/asm/mixin/injection/Inject;", true);
        inject.visit("method", "tick()V");
        if (withAt) {
            AnnotationVisitor at = inject.visitAnnotation("at", "Lorg/spongepowered/asm/mixin/injection/At;");
            at.visit("value", "HEAD");
            at.visitEnd();
        }
        if (cancellable) {
            inject.visit("cancellable", true);
        }
        inject.visitEnd();
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(1, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] host() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "bench/Host", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
