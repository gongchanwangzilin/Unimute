package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

/**
 * 「判别式写在哪」是唯一的变量：同一份宿主、同一个目标方法、同一个被改的常量 {@code 41}，只换注解。
 *
 * <p>两档判决必须分开，因为上游把它们写成两条代码路径：
 *
 * <ul>
 *   <li>{@code @ModifyConstant} 不带 {@code constant} 元素 —— <b>合法</b>，按处理器返回类型匹配该类型的
 *       全部常量（{@code ModifyConstant.java:95} 的 {@code constant() default {}}、
 *       {@code ModifyConstantInjectionInfo.readInjectionPoints():58-66} 在列表为空时补一份
 *       {@code new AnnotationNode(Constant){log=true}}、{@code BeforeConstant.validateDiscriminator:204-213}
 *       在 c == 0 时把 matchByType 原样留成返回类型）。这里走 {@link ConstantMatch.Kind#BY_TYPE}，
 *       落 {@code APPLIED} + 台账 {@code @BY_TYPE=I}。</li>
 *   <li>{@code @Inject(at = @At("CONSTANT"))} 不带 {@code args} —— <b>不成立</b>，
 *       {@code BeforeConstant:185-188} 直接抛「No constant discriminator could be parsed」，
 *       我们按 {@code AT_CONSTANT_DISCRIMINATOR_MISSING} 硬拒，一件字节都不产出。</li>
 * </ul>
 *
 * <p>把前一档按拒绝处置，等于把上游合法的「按返回类型全匹配」判成模组写坏；把后一档按放行处置，
 * 等于我们替作者挑一个常量来改。两向都断，唯一变化的是判别式挂在哪个注解上。
 *
 * <p>夹具自带（{@code MixinFixture} 是冻结文件，不扩它）；「真的算对」那一步由
 * {@code ModifyConstantEngineTest#missingConstantElementMatchesByHandlerReturnType} 承担，
 * 这里只断分类与字节层面：放行的那档真的产出了带处理器调用的宿主字节，拒绝的那档一个类都没改写。
 */
class ConstantDiscriminatorSplitTest {

    private static final String HOST = "bench.SplitHost";
    private static final String MIXIN = "bench.SplitMixin";

    private static final String MIXIN_ANNOTATION = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String MODIFY_CONSTANT =
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String CALLBACK_INFO =
            "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    private static final String SELECTOR = "compute(I)I";
    private static final String DESCRIPTOR = "(I)I";
    private static final String HANDLER_CALL = "call " + MIXIN.replace('.', '/') + ".doubleIt";

    /** 宿主：{@code compute(int x) = x + 41}。两档共用同一份字节。 */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HOST.replace('.', '/'), null, "java/lang/Object", null);
        handler(writer, "<init>", "()V", body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            body.visitInsn(Opcodes.RETURN);
        });
        handler(writer, "compute", DESCRIPTOR, body -> {
            body.visitVarInsn(Opcodes.ILOAD, 1);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitInsn(Opcodes.IRETURN);
        });
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code doubleIt(int x) = x * 2}：返回类型是 {@code int}，这正是 BY_TYPE 匹配用的那一维。 */
    private static void doubleIt(MethodVisitor body) {
        body.visitVarInsn(Opcodes.ILOAD, 0);
        body.visitInsn(Opcodes.ICONST_2);
        body.visitInsn(Opcodes.IMUL);
        body.visitInsn(Opcodes.IRETURN);
    }

    /** {@code @ModifyConstant(method = "compute(I)I")}：常量的判别式元素整个不写。 */
    private static byte[] modifyConstantWithoutDiscriminator() {
        return mixin(visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(MODIFY_CONSTANT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, SELECTOR);
            methods.visitEnd();
            annotation.visitEnd();
        }, "doubleIt", DESCRIPTOR, ConstantDiscriminatorSplitTest::doubleIt);
    }

    /** {@code @Inject(method = "compute(I)I", at = @At("CONSTANT"))}：{@code args} 一个都不写。 */
    private static byte[] injectAtConstantWithoutArgs() {
        return mixin(visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(INJECT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, SELECTOR);
            methods.visitEnd();
            AnnotationVisitor at = annotation.visitAnnotation("at", AT);
            at.visit("value", "CONSTANT");
            at.visitEnd();
            annotation.visitEnd();
        }, "doubleIt", "(I" + CALLBACK_INFO + ")V", body -> {
            body.visitVarInsn(Opcodes.ILOAD, 0);
            body.visitInsn(Opcodes.ICONST_2);
            body.visitInsn(Opcodes.IMUL);
            body.visitInsn(Opcodes.POP);
            body.visitInsn(Opcodes.RETURN);
        });
    }

    @Test
    void missingConstantElementOnModifyConstantIsAcceptedAndTheConstantIsReplaced() throws Exception {
        byte[] mixin = modifyConstantWithoutDiscriminator();
        InjectionEngine.Outcome outcome = apply(mixin);

        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "缺 constant 元素是上游合法写法（constant() default {}），不许进拒绝：" + outcome.ledger());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).get(0).site().contains("@BY_TYPE=I"),
                "按处理器返回类型匹配，不是按值：" + outcome.of(InjectionEngine.Status.APPLIED).get(0).site());

        List<String> landed = instructions(transformedHost(outcome), "compute", DESCRIPTOR);
        assertTrue(landed.stream().anyMatch(text -> text.startsWith(HANDLER_CALL)),
                "常量 41 那处真的换成了处理器调用：" + landed);
        assertEquals(1 + 41 * 2,
                ((Number) invokeTransformedHost(outcome, mixin, 1)).intValue(),
                "运行期拿到的是处理器的结果，不是原常量");
    }

    @Test
    void missingArgsOnAtConstantIsRefusedWithItsCode() {
        InjectionEngine.Outcome outcome = apply(injectAtConstantWithoutArgs());

        assertEquals(List.of("AT_CONSTANT_DISCRIMINATOR_MISSING"), codes(outcome), outcome.ledger().toString());
        assertTrue(outcome.transformedClasses().isEmpty(), "拒绝时不得产出改写后的字节");

        String detail = outcome.of(InjectionEngine.Status.REFUSED).get(0).detail();
        assertTrue(detail.contains("没有 args 判别式"), detail);
        assertFalse(outcome.complete(), "解析期拒绝也必须出现在台账里");
    }

    // ---------------------------------------------------------------- 夹具

    private static byte[] mixin(
            Consumer<MethodVisitor> annotation, String handlerName, String handlerDescriptor,
            Consumer<MethodVisitor> body) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN_ANNOTATION, true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        targets.visitEnd();
        mixin.visitEnd();

        MethodVisitor visitor = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, handlerName, handlerDescriptor, null, null);
        visitor.visitCode();
        body.accept(visitor);
        visitor.visitMaxs(0, 0);
        annotation.accept(visitor);
        visitor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void handler(ClassWriter writer, String name, String descriptor, Consumer<MethodVisitor> body) {
        MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        visitor.visitCode();
        body.accept(visitor);
        visitor.visitMaxs(0, 0);
        visitor.visitEnd();
    }

    private static InjectionEngine.Outcome apply(byte[] mixinBytes) {
        return InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, mixinBytes)),
                new InjectionEngine.Targets(Map.of(HOST.replace('.', '/'), host()), Map.of()));
    }

    private static byte[] transformedHost(InjectionEngine.Outcome outcome) {
        byte[] bytes = outcome.transformedClasses().get(HOST.replace('.', '/'));
        assertTrue(bytes != null, "没有改写后的宿主字节，台账是 " + outcome.ledger());
        return bytes;
    }

    private static List<String> codes(InjectionEngine.Outcome outcome) {
        return outcome.of(InjectionEngine.Status.REFUSED).stream()
                .map(InjectionEngine.LedgerEntry::code)
                .toList();
    }

    /** 改写后的目标方法指令文本：只留能看出「处理器调用落在哪」的那几类。 */
    private static List<String> instructions(byte[] classBytes, String methodName, String descriptor) {
        ClassNode node = new ClassNode();
        new ClassReader(classBytes).accept(node, 0);
        List<String> text = new ArrayList<>();
        for (MethodNode method : node.methods) {
            if (!method.name.equals(methodName) || !method.desc.equals(descriptor)) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call) {
                    text.add("call " + call.owner + "." + call.name + call.desc);
                } else if (insn instanceof LdcInsnNode ldc) {
                    text.add("ldc " + ldc.cst);
                } else if (insn instanceof TypeInsnNode type) {
                    text.add("type " + type.getOpcode() + " " + type.desc);
                } else if (insn instanceof IntInsnNode push) {
                    text.add("push " + push.operand);
                } else if (insn.getOpcode() >= 0) {
                    text.add("insn " + insn.getOpcode());
                }
            }
        }
        return text;
    }

    /** 把改写后的宿主与 Mixin 一起定义出来，调目标方法，取它的返回值。 */
    private static Object invokeTransformedHost(InjectionEngine.Outcome outcome, byte[] mixinBytes, int argument)
            throws Exception {
        byte[] hostBytes = transformedHost(outcome);
        ClassLoader loader = new ClassLoader(ConstantDiscriminatorSplitTest.class.getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                if (HOST.equals(name)) {
                    return defineClass(name, hostBytes, 0, hostBytes.length);
                }
                if (MIXIN.equals(name)) {
                    return defineClass(name, mixinBytes, 0, mixinBytes.length);
                }
                throw new ClassNotFoundException(name);
            }
        };
        Class<?> type = Class.forName(HOST, true, loader);
        Object instance = type.getDeclaredConstructor().newInstance();
        Method target = type.getDeclaredMethod("compute", int.class);
        return target.invoke(instance, argument);
    }
}
