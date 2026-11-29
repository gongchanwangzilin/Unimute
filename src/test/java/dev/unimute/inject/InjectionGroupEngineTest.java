package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @Group} 的计数核对：一组注入合起来至少要落成几处、至多几处。
 *
 * <p>口径取自上游 {@code InjectorGroupInfo}（{@code getMinRequired()} 把未声明的 {@code min} 折成 1、
 * {@code validate()} 用组内各成员实际落点数之和与 min/max 比）与 {@code MixinTargetContext.postApply}
 * 的验证时机：组的作用域是「一个 Mixin 类 × 一个目标类」，失败是整类不成立，不是少落一处。
 *
 * <p>只有<b>带 {@code @Group} 的处理器</b>进组：上游对没写 {@code @Group} 的处理器返回 {@code NO_GROUP}，
 * 那张表根本不进校验循环，所以「没写」不是「默认组」。
 */
class InjectionGroupEngineTest {

    private static final String HOST = "bench.Host";
    private static final String MIXIN = "bench.GroupMixin";

    private static final String MODIFY_CONSTANT =
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;";
    private static final String CONSTANT = "Lorg/spongepowered/asm/mixin/injection/Constant;";
    private static final String GROUP = "Lorg/spongepowered/asm/mixin/injection/Group;";

    // ---------------------------------------------------------------- 夹具

    /**
     * {@code add(int x) = x + 41}、{@code addTwice(int x) = x + 41 + 41}、{@code tag() = "old"}。
     *
     * <p>三条目标方法各自动到的常量互不重叠，这样「两条处理器都落成」不会被前一条改掉后一条的判别对象。
     */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HOST.replace('.', '/'), null, "java/lang/Object", null);
        method(writer, "<init>", "()V", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            body.visitInsn(Opcodes.RETURN);
        });
        method(writer, "add", "(I)I", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ILOAD, 1);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitInsn(Opcodes.IRETURN);
        });
        method(writer, "addTwice", "(I)I", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ILOAD, 1);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitInsn(Opcodes.IRETURN);
        });
        method(writer, "tag", "()Ljava/lang/String;", Opcodes.ACC_PUBLIC, body -> {
            body.visitLdcInsn("old");
            body.visitInsn(Opcodes.ARETURN);
        });
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void method(
            ClassWriter writer, String name, String descriptor, int access, Consumer<MethodVisitor> body) {
        MethodVisitor visitor = writer.visitMethod(access, name, descriptor, null, null);
        visitor.visitCode();
        body.accept(visitor);
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
    }

    private record Handler_(String name, String descriptor, Consumer<MethodVisitor> body,
            Consumer<MethodVisitor> annotations) {}

    private static byte[] mixin(List<Handler_> handlers) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixinAnnotation = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixinAnnotation.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        targets.visitEnd();
        mixinAnnotation.visitEnd();
        for (Handler_ handler : handlers) {
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, handler.name(), handler.descriptor(), null, null);
            visitor.visitCode();
            handler.body().accept(visitor);
            visitor.visitMaxs(0, 0);
            handler.annotations().accept(visitor);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Consumer<MethodVisitor> modifyConstant(String target, int intValue) {
        return visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(MODIFY_CONSTANT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, target);
            methods.visitEnd();
            AnnotationVisitor constants = annotation.visitArray("constant");
            AnnotationVisitor constant = constants.visitAnnotation(null, CONSTANT);
            constant.visit("intValue", intValue);
            constant.visitEnd();
            constants.visitEnd();
            annotation.visitEnd();
        };
    }

    private static Consumer<MethodVisitor> modifyString(String target, String value) {
        return visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(MODIFY_CONSTANT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, target);
            methods.visitEnd();
            AnnotationVisitor constants = annotation.visitArray("constant");
            AnnotationVisitor constant = constants.visitAnnotation(null, CONSTANT);
            constant.visit("stringValue", value);
            constant.visitEnd();
            constants.visitEnd();
            annotation.visitEnd();
        };
    }

    private static Consumer<MethodVisitor> group(String name, Integer min, Integer max) {
        return visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(GROUP, true);
            annotation.visit("name", name);
            if (min != null) {
                annotation.visit("min", min.intValue());
            }
            if (max != null) {
                annotation.visit("max", max.intValue());
            }
            annotation.visitEnd();
        };
    }

    private static Consumer<MethodVisitor> with(Consumer<MethodVisitor> first, Consumer<MethodVisitor> second) {
        return visitor -> {
            first.accept(visitor);
            second.accept(visitor);
        };
    }

    private static Consumer<MethodVisitor> returningInt(int value) {
        return body -> {
            body.visitLdcInsn(value);
            body.visitInsn(Opcodes.IRETURN);
        };
    }

    private static InjectionEngine.Outcome apply(byte[] mixinBytes) {
        return InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, mixinBytes)),
                new InjectionEngine.Targets(Map.of(HOST.replace('.', '/'), host()), Map.of()));
    }

    private static List<String> refusedCodes(InjectionEngine.Outcome outcome) {
        return outcome.of(InjectionEngine.Status.REFUSED).stream()
                .map(InjectionEngine.LedgerEntry::code)
                .toList();
    }

    // ---------------------------------------------------------------- 用例

    @Test
    void groupWhoseMembersAllLandIsApplied() {
        byte[] mixinBytes = mixin(List.of(
                new Handler_("first", "(I)I", returningInt(0),
                        with(modifyConstant("add(I)I", 41), group("pair", 2, null))),
                new Handler_("second", "(I)I", returningInt(0),
                        with(modifyConstant("addTwice(I)I", 41), group("pair", 2, null)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(2, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty());
        assertTrue(outcome.transformedClasses().containsKey(HOST.replace('.', '/')));
    }

    @Test
    void groupMinUnmetWithdrawsEveryAppliedRowOfTheClass() {
        byte[] mixinBytes = mixin(List.of(
                new Handler_("first", "(I)I", returningInt(0),
                        with(modifyConstant("add(I)I", 41), group("pair", 2, null))),
                new Handler_("second", "(I)I", returningInt(0),
                        with(modifyConstant("addTwice(I)I", 99), group("pair", 2, null)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertTrue(refusedCodes(outcome).contains("GROUP_MIN_UNMET"), outcome.ledger().toString());
        assertTrue(outcome.transformedClasses().isEmpty(),
                "组计数不足是上游的硬失败：本类一条都不许写入");
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).isEmpty(),
                "已应用的那条必须被撤回，台账不许留着「已落地」");
        String detail = outcome.of(InjectionEngine.Status.REFUSED).stream()
                .filter(entry -> entry.code().equals("GROUP_MIN_UNMET"))
                .findFirst()
                .orElseThrow()
                .detail();
        assertTrue(detail.contains("共落成 1 处"), detail);
        assertTrue(detail.contains("至少 2 处"), detail);
    }

    @Test
    void groupMaxExceededWithdrawsEveryAppliedRowOfTheClass() {
        byte[] mixinBytes = mixin(List.of(new Handler_("both", "(I)I", returningInt(0),
                with(modifyConstant("addTwice(I)I", 41), group("single", null, 1)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertTrue(refusedCodes(outcome).contains("GROUP_MAX_EXCEEDED"), outcome.ledger().toString());
        assertTrue(outcome.transformedClasses().isEmpty());
    }

    @Test
    void handlerWithoutGroupAnnotationIsNotPartOfAnyGroup() {
        byte[] mixinBytes = mixin(List.of(
                new Handler_("grouped", "(I)I", returningInt(0),
                        with(modifyConstant("add(I)I", 41), group("solo", 1, null))),
                new Handler_("loose", "(Ljava/lang/String;)Ljava/lang/String;", body -> {
                    body.visitVarInsn(Opcodes.ALOAD, 0);
                    body.visitInsn(Opcodes.ARETURN);
                }, modifyString("tag()Ljava/lang/String;", "old"))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(2, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "没写 @Group 的处理器不进组，也不该被别的组的 min 带上");
    }

    @Test
    void groupMinZeroIsRefusedAtParseTimeLikeUpstream() {
        byte[] mixinBytes = mixin(List.of(new Handler_("first", "(I)I", returningInt(0),
                with(modifyConstant("add(I)I", 41), group("pair", 0, null)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(List.of("GROUP_CONSTRAINT_INVALID"), refusedCodes(outcome), outcome.ledger().toString());
        assertFalse(outcome.complete());
        assertTrue(outcome.transformedClasses().isEmpty());
    }

    @Test
    void unsetMinStillRequiresOneInjectionLikeUpstreamGetMinRequired() {
        byte[] mixinBytes = mixin(List.of(new Handler_("first", "(I)I", returningInt(0),
                with(modifyConstant("add(I)I", 99), group("pair", null, null)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertTrue(refusedCodes(outcome).contains("GROUP_MIN_UNMET"), outcome.ledger().toString());
        String detail = outcome.of(InjectionEngine.Status.REFUSED).stream()
                .filter(entry -> entry.code().equals("GROUP_MIN_UNMET"))
                .findFirst()
                .orElseThrow()
                .detail();
        assertTrue(detail.contains("至少 1 处"), "未写 min 时上游 getMinRequired() 给 1：" + detail);
    }
}
