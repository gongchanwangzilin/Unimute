package dev.unimute.inject.arg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.InjectionEngine;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * {@code @ModifyArg} 的<b>落地</b>：解析出计划只是一半，字节要真的写得出来、还得过校验器。
 *
 * <p>存在的理由是一次真实的缺口：{@code ModifyArgTest} 覆盖了 index 选择器的解析与定位，但那条路只回答
 * 「该改第几个实参」，从不写字节。于是「按 index 改写会产出一份过不了校验器的类」这件事，只要没人走过
 * 整条装配路径就一直不可见——症状只是一行 {@code INJECT_OUTPUT_BYTECODE_INVALID}。
 *
 * <p>两条用例的唯一变量是被改实参<b>在栈上的位置</b>：index=0（非栈顶）与 index=1（栈顶）。只做其中一条时，
 * 另一种位置写坏了也不会红——「只有一条的判据通常是从没触发过的那个方向」。
 *
 * <p>处理器必须是 static：{@code @ModifyArg} 的实例处理器要靠 MixinMerge 把混合类实例压进调用，那是另一条
 * 路径；这里要证的是「按 index 拼出来的调用点与栈形状对不对」。
 */
class ModifyArgAppliedShapeTest {

    private static final String HOST = "com.example.host.RenderBridge";
    private static final String MIXIN = "com.example.mixin.RenderMixin";
    private static final String SINK = "com/example/host/Sink";

    private static final String MIXIN_ANNOTATION = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String MODIFY_ARG_ANNOTATION = "Lorg/spongepowered/asm/mixin/injection/ModifyArg;";
    private static final String AT_ANNOTATION = "Lorg/spongepowered/asm/mixin/injection/At;";

    private static byte[] host() {
        return host(true);
    }

    /** 目标方法是不是 static。实例方法多一个接收者槽，实参位置与栈形状都跟着变。 */
    private static byte[] host(boolean staticMethod) {
        ArgFixture.Host host = ArgFixture.host(HOST);
        java.util.function.Consumer<ArgFixture.Steps> body = steps -> steps
                .iconst(1)
                .iconst(2)
                .invokeStatic(SINK, "mix", "(II)V")
                .returnVoid();
        return (staticMethod ? host.staticMethod("call", "()V", body) : host.method("call", "()V", body)).build();
    }

    /** 一个 {@code @Mixin(targets=Host)} + 静态处理器 {@code onArg(I)I}，改写第 {@code index} 个实参。 */
    private static byte[] mixin(int index) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixin = writer.visitAnnotation(MIXIN_ANNOTATION, true);
        AnnotationVisitor targets = mixin.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        targets.visitEnd();
        mixin.visitEnd();

        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onArg", "(I)I", null, null);
        method.visitCode();
        method.visitVarInsn(Opcodes.ILOAD, 0);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 1);

        AnnotationVisitor annotation = method.visitAnnotation(MODIFY_ARG_ANNOTATION, true);
        AnnotationVisitor selectors = annotation.visitArray("method");
        selectors.visit(null, "call()V");
        selectors.visitEnd();
        AnnotationVisitor at = annotation.visitAnnotation("at", AT_ANNOTATION);
        at.visit("value", "INVOKE");
        at.visit("target", "L" + SINK + ";mix(II)V");
        at.visit("ordinal", 0);
        at.visitEnd();
        annotation.visit("index", index);
        annotation.visitEnd();

        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    @Test
    void rewritingTheFirstOfTwoArgumentsLeavesVerifiableBytes() {
        assertRewritten(0);
    }

    @Test
    void rewritingTheLastOfTwoArgumentsLeavesVerifiableBytes() {
        assertRewritten(1);
    }

    /**
     * 目标方法是<b>实例</b>方法：实参从槽 1 起，接收者在槽 0。位置错一格写出来的调用点仍然「看起来对」，
     * 只有校验器能抓住。
     */
    @Test
    void rewritingArgumentsOfAnInstanceTargetLeavesVerifiableBytes() {
        assertRewritten(0, false);
    }

    private static void assertRewritten(int index) {
        assertRewritten(index, true);
    }

    private static void assertRewritten(int index, boolean staticTarget) {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(new InjectionEngine.MixinSource(MIXIN, mixin(index))),
                new InjectionEngine.Targets(Map.of(HOST.replace('.', '/'), host(staticTarget)), Map.of()));

        String ledger = outcome.ledger().toString();
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "index=" + index + " 的显式实参改写必须真的落地；台账：" + ledger);
        assertTrue(outcome.transformedClasses().containsKey(HOST.replace('.', '/')),
                "落地了就必须交回改写后的字节；台账：" + ledger);
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "没有理由拒绝一条能落地的改写；台账：" + ledger);
    }
}
