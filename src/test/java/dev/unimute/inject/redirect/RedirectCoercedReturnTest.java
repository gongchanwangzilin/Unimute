package dev.unimute.inject.redirect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.injectAt.TransformFixtures;
import dev.unimute.inject.injectAt.TransformResult;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 处理器返回值这一位：{@code @Coerce} 让处理器可以声明一个比目标更宽的返回类型，代价是我们必须在调用后补
 * {@code CHECKCAST}。
 *
 * <p>判据出自上游：{@code Injector#validateParams} 用 {@code checkCoerce(-1, …)} 读「方法级 {@code @Coerce}」，
 * {@code RedirectInjector:407} 按它决定是否发 {@code CHECKCAST}。语料里真有这一形态——modernfix 的
 * {@code FlagManagerMixin#getFlag(Object,String)} 声明返回 {@code Object} 去重定向 {@code getOrCreateFlag}。
 *
 * <p>两条用例缺一不可：一条证明「标了 {@code @Coerce} 的宽返回放行且真的发了 CHECKCAST」（该放的放了），
 * 一条证明「没标的不匹配仍然拒绝」（该拒的拒了）。只留一条的话，把实现删掉、改成无脑放行或改成无脑拒绝，
 * 另一条都还是绿的。
 */
class RedirectCoercedReturnTest {

    private static final String CLOCK = "bench/Clock";
    private static final String TICKER = "bench/Ticker";
    private static final String FIELD = "TICKER";
    private static final String FIELD_KEY = "L" + CLOCK + ";" + FIELD + ":L" + TICKER + ";";
    private static final String COERCE = "Lorg/spongepowered/asm/mixin/injection/Coerce;";

    /** 每条指令的文本：字段访问、调用与类型转换分开记。 */
    private static List<String> instructions(byte[] bytes) {
        List<String> steps = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (!"run".equals(name) || !"()V".equals(descriptor)) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitInsn(int opcode) {
                        steps.add("insn " + opcode);
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                        steps.add("field " + opcode + " " + owner + " " + name + " " + descriptor);
                    }

                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String name, String descriptor, boolean isInterface) {
                        steps.add("call " + owner + " " + name + " " + descriptor);
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        steps.add("type " + opcode + " " + type);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return List.copyOf(steps);
    }

    /** 一个返回 {@code Object} 的静态处理器；{@code coerce} 为真时在方法上写 {@code @Coerce}。 */
    private static byte[] handlerClass(boolean coerce) {
        return handlerClass(coerce, "Ljava/lang/Object;");
    }

    /** 同上，返回类型可指定：用来构造「标了 @Coerce 但我们判不了这个宽度」那一档。 */
    private static byte[] handlerClass(boolean coerce, String returnType) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "bench/Handler", null, "java/lang/Object", null);
        writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
                .visitCode();
        writer.visitEnd();
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onField", "()" + returnType, null, null);
        if (coerce) {
            method.visitAnnotation(COERCE, false).visitEnd();
        }
        method.visitCode();
        method.visitInsn(Opcodes.ACONST_NULL);
        method.visitInsn(Opcodes.ARETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static TransformResult transform(boolean coerce) {
        return transform(coerce, "Ljava/lang/Object;");
    }

    private static TransformResult transform(boolean coerce, String returnType) {
        byte[] host = TransformFixtures.host("run", "()V", visitor -> {
            visitor.visitFieldInsn(Opcodes.GETSTATIC, CLOCK, FIELD, "L" + TICKER + ";");
            visitor.visitInsn(Opcodes.POP);
            visitor.visitInsn(Opcodes.RETURN);
        });
        return RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "()V", "onField()" + returnType, AtKind.FIELD, FIELD_KEY, null)),
                TransformFixtures.handlers(TransformFixtures.HANDLER, handlerClass(coerce, returnType)));
    }

    @Test
    void coercedObjectReturnIsAcceptedAndCastBackToTheTargetType() {
        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, transform(true));

        assertEquals(
                List.of("call bench/Handler onField ()Ljava/lang/Object;",
                        "type " + Opcodes.CHECKCAST + " bench/Ticker",
                        "insn " + Opcodes.POP,
                        "insn " + Opcodes.RETURN),
                instructions(transformed.bytes()),
                "标了 @Coerce 的宽返回要放行，并在调用后按目标类型补 CHECKCAST——少了这一步，"
                        + "类加载时校验器会判「找到 Object、要 Ticker」");
    }

    @Test
    void coercedWidthWeCannotJudgeIsRecordedAsOurOwnDebt() {
        // Number 不是 Ticker 的父类型吗？不是——Ticker 不继承 Number。这样一个宽度上游靠类层级表判得出来，
        // 我们判不了，于是必须落「我方债」那一档，而不是模组签名错误那一档。
        TransformResult result = transform(true, "Ljava/lang/Number;");

        List<String> codes = assertInstanceOf(TransformResult.Rejected.class, result).rejections().stream()
                .map(rejection -> rejection.code().name())
                .toList();
        assertTrue(codes.contains("HANDLER_COERCION_UNSUPPORTED"),
                "标了 @Coerce 而宽度判不了，是我们缺类层级表，不记模组缺陷：" + codes);
    }

    @Test
    void widerReturnWithoutCoerceIsStillRefusedWithTheDescriptorCode() {
        TransformResult result = transform(false);

        List<String> codes = assertInstanceOf(TransformResult.Rejected.class, result).rejections().stream()
                .map(rejection -> rejection.code().name())
                .toList();
        assertTrue(codes.contains("REDIRECT_HANDLER_DESCRIPTOR_MISMATCH"),
                "没标 @Coerce 的宽返回必须拒绝，不能靠一次 CHECKCAST 悄悄放过去：" + codes);
    }
}
