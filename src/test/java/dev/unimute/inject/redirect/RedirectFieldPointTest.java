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
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code @Redirect} 打在字段读写上（{@code @At("FIELD")}）的正例。
 *
 * <p>存在的理由：{@code RedirectTransform#replaceField} 已经落地，而登记在册的用例只有一条
 * 「FIELD 不支持」的负例（{@code RedirectTransformTest#fieldInjectionPointIsRefusedWithCode}）。
 * 只留负例，能力就在账上等于没有——删掉实现、改成无脑拒绝，测试照样绿。所以这里从读者一侧证明：
 * 写进去的字节里 {@code GETSTATIC} 真的换成了处理器调用，而且父类型里的字段访问不受影响。
 */
class RedirectFieldPointTest {

    private static final String CLOCK = "bench/Clock";
    private static final String FIELD = "TICKS";
    private static final String CLOCK_FIELD = "L" + CLOCK + ";" + FIELD + ":I";
    private static final String MEMBER = "run()V";

    /** 每条指令的文本：字段访问与调用分开记，{@code TransformFixtures#steps} 看不见字段指令。 */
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
                };
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return List.copyOf(steps);
    }

    private static TransformResult transform(String atTarget) {
        byte[] host = TransformFixtures.host("run", "()V", visitor -> {
            visitor.visitFieldInsn(Opcodes.GETSTATIC, CLOCK, FIELD, "I");
            visitor.visitInsn(Opcodes.POP);
            visitor.visitInsn(Opcodes.RETURN);
        });
        return RedirectTransform.apply(
                host,
                List.of(TransformFixtures.redirectPlan(
                        "run", "()V", "onField()I", AtKind.FIELD, atTarget, null)),
                TransformFixtures.handlers(
                        TransformFixtures.handlerClass(TransformFixtures.HANDLER, "onField()I")));
    }

    @Test
    void staticFieldReadIsReplacedByTheHandlerCall() {
        TransformResult.Transformed transformed = assertInstanceOf(TransformResult.Transformed.class, transform(CLOCK_FIELD));

        assertEquals(
                List.of("call " + TransformFixtures.HANDLER.replace('.', '/') + " onField ()I",
                        "insn " + Opcodes.POP,
                        "insn " + Opcodes.RETURN),
                instructions(transformed.bytes()),
                "字段读要被换掉，处理器的返回值接着喂原来那条 POP");
    }

    @Test
    void fieldTargetThatTheMethodNeverTouchesIsRefusedWithTheAbsentCode() {
        TransformResult result = transform("L" + CLOCK + ";OTHER:I");

        List<String> codes = assertInstanceOf(TransformResult.Rejected.class, result).rejections().stream()
                .map(rejection -> rejection.code().name())
                .toList();
        assertTrue(codes.contains("AT_TARGET_ABSENT_IN_METHOD"),
                "方法里没有这条字段访问时，归因是「这个目标在这条方法里不存在」，不是「我们没实现」：" + codes);
    }
}
