package dev.unimute.inject.injectAt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.AtKind;
import dev.unimute.inject.InjectionKind;
import dev.unimute.inject.InjectionPlan;
import dev.unimute.inject.InjectionPoint;
import dev.unimute.inject.SourceRef;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 静态处理器把接收者写在第一个形参上时的三分法（上游 {@code CallbackInjector#checkDescriptor} 的
 * {@code @Coerce} 那条分支）。
 *
 * <p>三种结局各有判据，缺一种就会把一个真实形态记成模组的错：
 * <ol>
 *   <li>形参类型 == 宿主类 → 直接压 {@code this}，不转换；</li>
 *   <li>形参类型 == 别的类/接口、且标了 {@code @Coerce} → 压 {@code this} 之后按声明类型
 *       {@code CHECKCAST}（不做这一步就是把「合入后一定相容」当成前提，赌输了是运行期
 *       {@code VerifyError}）；</li>
 *   <li>形参类型 == 别的类、但没有 {@code @Coerce} → 拒绝（上游同样拒，因为接收者形参只能是目标类）。</li>
 * </ol>
 *
 * <p>{@code @Coerce} 是形参注解，写在字节码的 {@code RuntimeInvisibleParameterAnnotations} 里，
 * 所以要断言它真的被读到了，不能只看「没拒绝」。
 */
class CoerceReceiverTest {

    private static final String HOST = "bench.Host";
    private static final String HANDLER_CLASS = "bench/Coerced";
    private static final String DECLARED = "bench/Declared";
    private static final String CALLBACK_INFO = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
    private static final String COERCE = "Lorg/spongepowered/asm/mixin/injection/Coerce;";

    /** 带 {@code @Coerce}：压 {@code this} 之后要插一条 CHECKCAST，目标类型就是声明的那个类型。 */
    @Test
    void coercedReceiverIsCastToTheDeclaredTypeBeforeTheCall() {
        HandlerTable handlers = HandlerTable.of(Map.of(HANDLER_CLASS, handler(true)));

        assertEquals(java.util.Set.of(0), handlers.find(HANDLER_CLASS, handlerMember()).orElseThrow().coerced(),
                "@Coerce 必须从形参注解里读出来，而不是被当成没有");

        TransformResult result = InjectTransform.apply(
                instanceHost(), List.of(plan(handlerMember())), handlers);

        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, result);
        List<String> instructions = instructionsOf(transformed.bytes(), "tick()V");
        int cast = instructions.indexOf("typeinsn " + Opcodes.CHECKCAST + " " + DECLARED);
        int call = instructions.indexOf("call " + Opcodes.INVOKESTATIC + " " + HANDLER_CLASS + " onTick "
                + handlerDescriptor());
        assertTrue(cast >= 0, "调用前必须有 CHECKCAST 到声明类型：" + instructions);
        assertTrue(call > cast, "CHECKCAST 必须在调用之前：" + instructions);
        assertEquals("varinsn " + Opcodes.ALOAD + " 0", instructions.get(cast - 1),
                "CHECKCAST 紧跟在压入的 this 之后：" + instructions);
    }

    /** 没有 {@code @Coerce}：不是我们能承载的形态，带码拒绝，不许写出少一个实参的调用。 */
    @Test
    void receiverParameterWithoutCoerceIsRefused() {
        HandlerTable handlers = HandlerTable.of(Map.of(HANDLER_CLASS, handler(false)));

        assertEquals(java.util.Set.of(), handlers.find(HANDLER_CLASS, handlerMember()).orElseThrow().coerced());

        TransformResult result = InjectTransform.apply(
                instanceHost(), List.of(plan(handlerMember())), handlers);

        TransformResult.Rejected rejected = assertInstanceOf(TransformResult.Rejected.class, result);
        assertEquals(List.of(TransformRejectionCode.INJECT_HANDLER_PARAMETERS_MISMATCH), codes(rejected));
    }

    /** 形参类型就是宿主类：直接压 {@code this}，不许凭空多一条 CHECKCAST。 */
    @Test
    void receiverParameterOfHostTypeIsPassedWithoutCast() {
        String handlerName = "onTick";
        String handlerDescriptor = "(Lbench/Host;L" + CALLBACK_INFO + ";)V";
        String member = handlerName + handlerDescriptor;
        HandlerTable handlers = HandlerTable.of(Map.of(HANDLER_CLASS, handlerFor("bench/Host", false)));

        TransformResult result = InjectTransform.apply(instanceHost(), List.of(plan(member)), handlers);

        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, result);
        List<String> instructions = instructionsOf(transformed.bytes(), "tick()V");
        assertTrue(instructions.stream().noneMatch(text -> text.startsWith("typeinsn " + Opcodes.CHECKCAST)),
                "宿主类型直传即可，不需要转换：" + instructions);
        // 提取器把「操作码 owner 方法名 描述符」四段各用空格隔开打印，方法名与描述符是两个字段，
        // 所以期望串要用 name + " " + descriptor 拼，不能拿 member（name+descriptor 连写）当尾段——
        // 那样期望串里会出现 "onTick onTick(…)"，恒不可能成立。
        assertTrue(
                instructions.contains("call " + Opcodes.INVOKESTATIC + " " + HANDLER_CLASS + " "
                        + handlerName + " " + handlerDescriptor),
                "接收者形参是宿主类时按原样调用：" + instructions);
    }

    private static String handlerMember() {
        return "onTick" + handlerDescriptor();
    }

    private static String handlerDescriptor() {
        return "(L" + DECLARED + ";L" + CALLBACK_INFO + ";)V";
    }

    private static byte[] handler(boolean coerced) {
        return handlerFor(DECLARED, coerced);
    }

    /** 合成一个静态处理器，第一形参是 {@code receiverType}；{@code coerced} 决定要不要写 {@code @Coerce}。 */
    private static byte[] handlerFor(String receiverType, boolean coerced) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HANDLER_CLASS, null, "java/lang/Object", null);
        String descriptor = "(L" + receiverType + ";L" + CALLBACK_INFO + ";)V";
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onTick", descriptor, null, null);
        if (coerced) {
            AnnotationVisitor annotation = method.visitParameterAnnotation(0, COERCE, false);
            annotation.visitEnd();
        }
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 宿主上的目标是实例方法：接收者要有 {@code this} 可压，静态目标方法不算这个形态。 */
    private static byte[] instanceHost() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, HOST.replace('.', '/'), null,
                "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static InjectionPlan plan(String handler) {
        return new InjectionPlan(HOST, "tick", "()V", InjectionKind.INJECT, handler,
                Optional.of(new InjectionPoint(AtKind.HEAD, Optional.empty(), java.util.OptionalInt.empty())),
                Optional.empty(), new SourceRef(HANDLER_CLASS.replace('/', '.'), "@Inject", handler));
    }

    private static List<TransformRejectionCode> codes(TransformResult.Rejected rejected) {
        return rejected.rejections().stream().map(TransformRejection::code).toList();
    }

    /** 一个方法的指令流：调用、变量指令与类型指令分开记，顺序即执行顺序。 */
    private static List<String> instructionsOf(byte[] bytes, String member) {
        int parenthesis = member.indexOf('(');
        String wantedName = member.substring(0, parenthesis);
        String wantedDescriptor = member.substring(parenthesis);
        List<String> found = new ArrayList<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                if (!name.equals(wantedName) || !descriptor.equals(wantedDescriptor)) {
                    return null;
                }
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(
                            int opcode, String owner, String calledName, String calledDescriptor, boolean itf) {
                        found.add("call " + opcode + " " + owner + " " + calledName + " " + calledDescriptor);
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        found.add("typeinsn " + opcode + " " + type);
                    }

                    @Override
                    public void visitVarInsn(int opcode, int slot) {
                        found.add("varinsn " + opcode + " " + slot);
                    }
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return List.copyOf(found);
    }
}
