package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Inject(locals = LocalCapture.CAPTURE_*)} 的三档结局。
 *
 * <p>把它们折成一个布尔（「捕获失败 → 拒绝」）曾是这里的错，而且是<b>误杀方向</b>的错：
 * {@code CAPTURE_FAILSOFT} 的模组按上游写法声明「签名对不上就打印警告、跳过这个注入点」
 * （{@code CallbackInjector.java:470-500}），我们却一律拒绝整条注入，把写对的模组判死。
 *
 * <p>三条用例的唯一变量是 {@code locals} 的取值，宿主、处理器、落点全相同：
 *
 * <ul>
 *   <li>{@code CAPTURE_FAILSOFT} → 台账一行 {@code SKIPPED}，<b>制品不被拒</b>（反向锚：{@code REFUSED} 为空）；</li>
 *   <li>{@code CAPTURE_FAILHARD} → 台账一行 {@code REFUSED}，码是具体原因 {@code INJECT_LOCALS_SIGNATURE_UNMATCHED}；</li>
 *   <li>{@code CAPTURE_FAILEXCEPTION} → {@code REFUSED}，码是它专属的 {@code INJECT_LOCALS_FAIL_EXCEPTION}
 *       （上游在这一档生成必抛桩；我们在变换期停下，三档因此在台账上互不混淆）。</li>
 * </ul>
 *
 * <p>三条都要求台账里那一行仍写着「哪一处对不上」——跳过也要留痕，否则就是玩家少了功能而日志里什么都没有。
 */
class LocalsCaptureTristateTest {

    private static final String HOST = "bench.Host";
    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String CALLBACK_INFO =
            "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";
    private static final String LOCAL_CAPTURE =
            "Lorg/spongepowered/asm/mixin/injection/callback/LocalCapture;";
    /** 处理器在 CallbackInfo 之后要多收两个局部变量，而帧里只有一个——刻意造出「对不上」。 */
    private static final String HANDLER_DESCRIPTOR = "(" + CALLBACK_INFO + "II)V";

    @Test
    void failSoftSkipsTheInjectionPointAndTheArtifactIsNotRefused() {
        InjectionEngine.Outcome outcome = apply("CAPTURE_FAILSOFT");

        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "CAPTURE_FAILSOFT 是上游的「打印警告并跳过」，不许把整件制品判成拒绝: " + outcome.ledger());
        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), "跳过也要落一行台账，不许静默少做: " + outcome.ledger());
        assertEquals(TransformRejectionCodeHolder.SIGNATURE_UNMATCHED, skipped.get(0).code(),
                "跳过的原因仍是「形参对不上」，码不许为这一档另编一个: " + skipped.get(0));
        assertTrue(skipped.get(0).detail().contains("CAPTURE_FAILSOFT"),
                "理由里必须写出是哪一档语义导致跳过: " + skipped.get(0).detail());
        assertTrue(skipped.get(0).detail().contains("2") && skipped.get(0).detail().contains("1"),
                "理由要写清「要 2 个、帧里只有 1 个」: " + skipped.get(0).detail());
    }

    @Test
    void failHardRefusesWithTheConcreteCause() {
        InjectionEngine.Outcome outcome = apply("CAPTURE_FAILHARD");

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), "CAPTURE_FAILHARD 是上游硬失败: " + outcome.ledger());
        assertEquals(TransformRejectionCodeHolder.SIGNATURE_UNMATCHED, refused.get(0).code(),
                "硬失败的码要说清是哪一处对不上: " + refused.get(0));
        assertTrue(refused.get(0).detail().contains("CAPTURE_FAILHARD"),
                "理由里必须写出是哪一档语义: " + refused.get(0).detail());
    }

    @Test
    void failExceptionRefusesWithItsOwnCode() {
        InjectionEngine.Outcome outcome = apply("CAPTURE_FAILEXCEPTION");

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), "CAPTURE_FAILEXCEPTION 不是跳过: " + outcome.ledger());
        assertEquals("INJECT_LOCALS_FAIL_EXCEPTION", refused.get(0).code(),
                "这一档要能从码上认出来，否则三档在台账上分不出来: " + refused.get(0));
        assertTrue(refused.get(0).detail().contains("InjectionError"),
                "理由里要说明上游这一档是「必抛桩」，以及我们为什么在变换期停下: " + refused.get(0).detail());
        assertTrue(refused.get(0).detail().contains("2") && refused.get(0).detail().contains("1"),
                "理由要保留「要 2 个、帧里只有 1 个」这处具体原因: " + refused.get(0).detail());
    }

    /**
     * 重建计划时捕获模式必须跟着走——这是归位（{@code retarget}）曾经丢掉的那一维。
     *
     * <p>为什么在记录层测而不是走一遍归位：归位要先把目标成员解析到真实声明者，而解析期不推断继承
     * （{@code TARGET_MEMBER_UNRESOLVED}，那是另一条判据的事），用例会被挡在归位之前。引擎里的
     * {@code retarget} 现在只有一行——委派给 {@link InjectionPlan#withDeclaring}，所以守住
     * {@code withDeclaring} 与 {@code withGroup} 这两条重建路径，就守住了归位这一维。
     */
    @Test
    void rebuildingAPlanKeepsTheCaptureMode() {
        InjectionPlan plan = new InjectionPlan(
                HOST, "run", Optional.of("()V"), InjectionKind.INJECT, "onHead(" + HANDLER_DESCRIPTOR.substring(1),
                Optional.of(new InjectionPoint(AtKind.HEAD, Optional.empty(), OptionalInt.empty())),
                Optional.empty(),
                new SourceRef("bench.CaptureMixin", "@Inject", "onHead" + HANDLER_DESCRIPTOR),
                false, "run()V", Optional.empty(), OptionalInt.empty(), OptionalInt.empty(), Optional.empty(),
                OptionalInt.empty(), Optional.empty(), LocalsCapture.CAPTURE_FAILSOFT);

        assertEquals(LocalsCapture.CAPTURE_FAILSOFT,
                plan.withDeclaring("bench/Base").locals(),
                "换声明者（归位走的就是这条）不许把 locals 丢掉：丢了就是静默变回 NO_CAPTURE");
        assertEquals(LocalsCapture.CAPTURE_FAILSOFT,
                plan.withGroup(Optional.empty()).locals(),
                "补 @Group 那一维同样不许丢 locals");
    }

    /** 三档共用的夹具：唯一变量就是 {@code locals} 的取值。 */
    private static InjectionEngine.Outcome apply(String locals) {
        byte[] mixin = mixin(locals);
        return InjectionEngine.applyPerSource(
                List.of(new InjectionEngine.MixinSource("bench.CaptureMixin", mixin, 0)),
                new InjectionEngine.Targets(
                        Map.of(HOST.replace('.', '/'), host()),
                        Map.of("bench/CaptureMixin", mixin)),
                false);
    }

    /**
     * 宿主 {@code run()V}：形参之外有一个活着的局部变量（槽 1），并带局部变量表。
     *
     * <p>没有 LVT 时失败会落在「读不到调试信息」那一档，三档的区别就被另一条判据盖住了；
     * 这条用例要考的是「帧读到了、但处理器要的比帧多」。
     */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, HOST.replace('.', '/'), null,
                "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "run", "()V", null, null);
        method.visitCode();
        Label start = new Label();
        Label end = new Label();
        method.visitLabel(start);
        method.visitInsn(Opcodes.ICONST_1);
        method.visitVarInsn(Opcodes.ISTORE, 1);
        method.visitInsn(Opcodes.RETURN);
        method.visitLabel(end);
        method.visitLocalVariable("flag", "I", null, start, end, 1);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] mixin(String locals) {
        return mixin(locals, HOST);
    }

    /** 同一个处理器，换个 {@code @Mixin(targets=…)}：归位那条用例要把目标指到子类上。 */
    private static byte[] mixin(String locals, String targetClass) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "bench/CaptureMixin", null, "java/lang/Object", null);
        AnnotationVisitor mixinAnnotation = writer.visitAnnotation(MIXIN, true);
        AnnotationVisitor targets = mixinAnnotation.visitArray("targets");
        targets.visit(null, targetClass);
        targets.visitEnd();
        mixinAnnotation.visitEnd();

        MethodVisitor handler = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onHead", HANDLER_DESCRIPTOR, null, null);
        handler.visitCode();
        handler.visitInsn(Opcodes.RETURN);
        handler.visitMaxs(0, 4);
        AnnotationVisitor inject = handler.visitAnnotation(INJECT, true);
        AnnotationVisitor method = inject.visitArray("method");
        method.visit(null, "run()V");
        method.visitEnd();
        inject.visitEnum("locals", LOCAL_CAPTURE, locals);
        AnnotationVisitor at = inject.visitAnnotation("at", AT);
        at.visit("value", "HEAD");
        at.visitEnd();
        inject.visitEnd();
        handler.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * 台账码在变换层是枚举、在台账上是字符串；这里只引用一次，免得三个用例各写一遍字面量。
     *
     * <p>写成常量而不是三处字面量，是为了让「码名改了」只改一行——三个用例都断言同一个码，
     * 分头写就会有一处忘记跟着改，而那一处会静默通过（断言比的是一个已经不产出的名字）。
     */
    private static final class TransformRejectionCodeHolder {
        private static final String SIGNATURE_UNMATCHED =
                dev.unimute.inject.injectAt.TransformRejectionCode.INJECT_LOCALS_SIGNATURE_UNMATCHED.name();
    }
}
