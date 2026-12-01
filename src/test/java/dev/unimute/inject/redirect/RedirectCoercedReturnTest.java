package dev.unimute.inject.redirect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.TypeAssignability;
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
 * <p>宽度能不能放行由类型层级查询回答，三档各一条用例，且**唯一变量就是那一档答案**：
 * {@code YES} 放行并补强转、{@code NO} 归模组缺陷、{@code UNKNOWN} 归我方债。
 * 少了 {@code UNKNOWN} 这条，我们就分不出「模组写错」与「我们没数据」——而后者正是所有假缺口的上游。
 */
class RedirectCoercedReturnTest {

    private static final String CLOCK = "bench/Clock";
    private static final String TICKER = "bench/Ticker";
    private static final String BASE = "bench/Base";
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

    /** 一个静态处理器；{@code coerce} 为真时在方法上写 {@code @Coerce}。 */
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

    private static TransformResult transform(boolean coerce, String returnType, TypeAssignability types) {
        byte[] host = TransformFixtures.host("run", "()V", visitor -> {
            visitor.visitFieldInsn(Opcodes.GETSTATIC, CLOCK, FIELD, "L" + TICKER + ";");
            visitor.visitInsn(Opcodes.POP);
            visitor.visitInsn(Opcodes.RETURN);
        });
        return RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "()V", "onField()" + returnType, AtKind.FIELD, FIELD_KEY, null)),
                TransformFixtures.handlers(TransformFixtures.HANDLER, handlerClass(coerce, returnType)),
                java.util.Map.of(),
                types);
    }

    private static List<String> codesOf(TransformResult result) {
        return assertInstanceOf(TransformResult.Rejected.class, result).rejections().stream()
                .map(rejection -> rejection.code().name())
                .toList();
    }

    @Test
    void assignableWidthIsAcceptedAndCastBackToTheTargetType() {
        TransformResult.Transformed transformed = assertInstanceOf(
                TransformResult.Transformed.class,
                transform(true, "L" + BASE + ";", (from, to) -> TypeAssignability.Answer.YES));

        assertEquals(
                List.of("call bench/Handler onField ()Lbench/Base;",
                        "type " + Opcodes.CHECKCAST + " bench/Ticker",
                        "insn " + Opcodes.POP,
                        "insn " + Opcodes.RETURN),
                instructions(transformed.bytes()),
                "层级查询说能赋值，就要真放行并按目标类型补 CHECKCAST——少了这一步，类加载时校验器会判"
                        + "「找到 Base、要 Ticker」");
    }

    @Test
    void objectReturnNeedsNoHierarchyDataAtAll() {
        // Object 这一档不查表：凡引用类型都能赋给 Object，是 JVM 层面的事实。
        TransformResult.Transformed transformed = assertInstanceOf(
                TransformResult.Transformed.class,
                transform(true, "Ljava/lang/Object;", TypeAssignability.NONE));

        assertTrue(instructions(transformed.bytes()).contains("type " + Opcodes.CHECKCAST + " bench/Ticker"),
                "声明返回 Object 的宽返回必须补强转，且不需要等层级表就成立");
    }

    @Test
    void knownUnassignableWidthIsAModDefect() {
        List<String> codes = codesOf(transform(true, "L" + BASE + ";", (from, to) -> TypeAssignability.Answer.NO));

        assertTrue(codes.contains("REDIRECT_HANDLER_DESCRIPTOR_MISMATCH"),
                "确知不能赋值就是模组写错了，上游在同一个位置也会拒：" + codes);
        assertTrue(!codes.contains("HANDLER_COERCION_UNSUPPORTED"),
                "不能把「确知不能赋值」记成我方债——那会把模组的错算成我们的账：" + codes);
    }

    @Test
    void unknownWidthIsOurOwnDebt() {
        List<String> codes = codesOf(
                transform(true, "L" + BASE + ";", (from, to) -> TypeAssignability.Answer.UNKNOWN));

        assertTrue(codes.contains("HANDLER_COERCION_UNSUPPORTED"),
                "查不到层级就是我们的账，既不许当 YES 放行、也不许当 NO 记到模组头上：" + codes);
    }

    @Test
    void widerReturnWithoutCoerceIsStillRefusedWithTheDescriptorCode() {
        List<String> codes = codesOf(transform(false, "L" + BASE + ";", (from, to) -> TypeAssignability.Answer.YES));

        assertTrue(codes.contains("REDIRECT_HANDLER_DESCRIPTOR_MISMATCH"),
                "没标 @Coerce 的宽返回必须拒绝，即使层级查询说能赋值——放行它是改上游语义：" + codes);
    }
}
