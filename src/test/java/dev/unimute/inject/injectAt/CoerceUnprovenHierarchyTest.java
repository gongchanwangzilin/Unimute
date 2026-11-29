package dev.unimute.inject.injectAt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.SourceRef;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Coerce} 形参的协变判定必须分三态：是 / 不是 / 我们读不出层级。
 *
 * <p>第三态不许并进「不是」。并进去之后上层只能报 {@code INJECT_HANDLER_PARAMETERS_MISMATCH}，
 * 而那条拒绝在报表里是**模组的事**——真相是我们的宿主类表与 classpath 都没覆盖那条父链。
 * 把我们的覆盖缺口记成模组签名写错，是「假缺口比真缺口更贵」里最贵的一种：玩家以为模组坏了，
 * 我们也以为自己没欠账。
 */
class CoerceUnprovenHierarchyTest {

    private static final String HOST = "bench.Host";
    private static final String HANDLER_CLASS = "bench/Coerced";
    private static final String CALLBACK_INFO = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
    private static final String COERCE = "Lorg/spongepowered/asm/mixin/injection/Coerce;";

    private static final String TARGET_ARG = "bench/Sub";
    private static final String TARGET_DESCRIPTOR = "(L" + TARGET_ARG + ";)V";

    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, HOST.replace('.', '/'), null,
                "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "tick", TARGET_DESCRIPTOR, null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] handler(String declaredParam) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HANDLER_CLASS, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onTick",
                "(L" + declaredParam + ";L" + CALLBACK_INFO + ";)V", null, null);
        AnnotationVisitor annotation = method.visitParameterAnnotation(0, COERCE, false);
        annotation.visitEnd();
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] strippedClass(String internalName, String superName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null, superName, null);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static String handlerMember(String declaredParam) {
        return "onTick(L" + declaredParam + ";L" + CALLBACK_INFO + ";)V";
    }

    private static InjectionPlan plan(String handler) {
        return new InjectionPlan(HOST, "tick", TARGET_DESCRIPTOR, InjectionKind.INJECT, handler,
                Optional.of(new InjectionPoint(AtKind.HEAD, Optional.empty(), OptionalInt.empty())),
                Optional.empty(), new SourceRef(HANDLER_CLASS.replace('/', '.'), "@Inject", handler));
    }

    private static TransformResult apply(String declaredParam, Map<String, byte[]> classTable) {
        String member = handlerMember(declaredParam);
        return InjectTransform.apply(host(), List.of(plan(member)),
                HandlerTable.of(Map.of(HANDLER_CLASS, handler(declaredParam))), classTable);
    }

    /** 父链读得到且目标类型是声明类型的子类：按上游 {@code to.hasSuperClass(from)} 放行。 */
    @Test
    void subtypeOfTheDeclaredParameterIsAccepted() {
        TransformResult result = apply("bench/Base", Map.of(
                TARGET_ARG, strippedClass(TARGET_ARG, "bench/Base"),
                "bench/Base", strippedClass("bench/Base", "java/lang/Object")));

        assertInstanceOf(TransformResult.Transformed.class, result,
                "目标类型是声明类型的子类，@Coerce 应当放行：" + result);
    }

    /** 两者有层级可读、但彼此毫无关系：这是模组签名写错，报 {@code INJECT_HANDLER_PARAMETERS_MISMATCH}。 */
    @Test
    void unrelatedDeclaredParameterIsAModFault() {
        TransformResult result = apply("bench/Other", Map.of(
                TARGET_ARG, strippedClass(TARGET_ARG, "java/lang/Object"),
                "bench/Other", strippedClass("bench/Other", "java/lang/Object")));

        TransformResult.Rejected rejected = assertInstanceOf(TransformResult.Rejected.class, result);
        assertEquals(TransformRejectionCode.INJECT_HANDLER_PARAMETERS_MISMATCH,
                rejected.rejections().get(0).code());
    }

    /** 层级读不到：不许报成模组签名写错，而是我们自己索引覆盖的缺口。 */
    @Test
    void unreadableHierarchyIsOurDebtNotTheModsSignature() {
        TransformResult result = apply("bench/Base", Map.of());

        TransformResult.Rejected rejected = assertInstanceOf(TransformResult.Rejected.class, result);
        assertEquals(TransformRejectionCode.FRAME_HIERARCHY_UNRESOLVED, rejected.rejections().get(0).code(),
                "读不出层级不是「签名写错」，是「我们判不了」");
        String reason = rejected.rejections().get(0).reason();
        assertTrue(reason.contains("索引覆盖的缺口"), reason);
        assertTrue(reason.contains("bench.Sub"), "理由要点名是哪一对类型判不了：" + reason);
    }
}
