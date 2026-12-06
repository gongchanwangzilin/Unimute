package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

/**
 * {@code @At("CONSTANT")} 作为通用注入点：整条链（注解 → 计划 → 字节码）与三种拒绝。
 *
 * <p>判据对齐上游：{@code BeforeConstant(InjectionPointData)} 要求 {@code args} 里<b>恰好一个</b>常量判别式
 * （一个都没有或不止一个都是硬失败，{@code BeforeConstant.java:190-205}），匹配按
 * {@code matchesConstantInsn} 的值相等，{@code ordinal} 数的是<b>匹配到的第几条常量指令</b>
 * （{@code find} 里 {@code ordinal++} 只对命中项递增）。
 *
 * <p>「落在哪一条」不靠台账自述：这里断言改写后同一个成员的指令顺序——处理器调用必须排在
 * <b>判别式选中的那条常量之前</b>，且 {@code ordinal=1} 时只有第二处被插。
 */
class InjectConstantPointEngineTest {

    private static final String HOST = "bench.ConstPointHost";
    private static final String MIXIN = "bench.ConstPointMixin";
    private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
    private static final String AT = "Lorg/spongepowered/asm/mixin/injection/At;";
    private static final String SLICE = "Lorg/spongepowered/asm/mixin/injection/Slice;";
    private static final String CALLBACK_INFO = "Lorg/spongepowered/asm/mixin/injection/callback/CallbackInfo;";

    // ---------------------------------------------------------------- 宿主类

    /**
     * {@code mixed(int x) = (x + 41) * 7}（两个不同常量）、
     * {@code twice(int x) = x + 41 + 41}（两处同值常量，用来验 {@code ordinal}）。
     */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HOST.replace('.', '/'), null, "java/lang/Object", null);
        method(writer, "<init>", "()V", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            body.visitInsn(Opcodes.RETURN);
        });
        method(writer, "mixed", "(I)I", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ILOAD, 1);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitIntInsn(Opcodes.BIPUSH, 7);
            body.visitInsn(Opcodes.IMUL);
            body.visitInsn(Opcodes.IRETURN);
        });
        method(writer, "twice", "(I)I", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ILOAD, 1);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitInsn(Opcodes.IRETURN);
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

    // ---------------------------------------------------------------- Mixin 类

    private record Handler_(String name, String descriptor, Consumer<MethodVisitor> annotations) {}

    private static byte[] mixin(Handler_ handler) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, MIXIN.replace('.', '/'), null, "java/lang/Object", null);
        AnnotationVisitor mixinAnnotation = writer.visitAnnotation("Lorg/spongepowered/asm/mixin/Mixin;", true);
        AnnotationVisitor targets = mixinAnnotation.visitArray("value");
        targets.visit(null, Type.getObjectType(HOST.replace('.', '/')));
        targets.visitEnd();
        mixinAnnotation.visitEnd();
        MethodVisitor visitor = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, handler.name(), handler.descriptor(), null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 0);
        handler.annotations().accept(visitor);
        visitor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * {@code @Inject(method = target, at = @At(value = "CONSTANT", args = {...}, ordinal = n, shift = ...))}，
     * 可选 {@code slice = @Slice(from = @At("HEAD"), to = @At("CONSTANT", args = {...}))}。
     */
    private static Consumer<MethodVisitor> injectAtConstant(
            String target, List<String> args, Integer ordinal, String shift, List<String> sliceToArgs) {
        return visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(INJECT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, target);
            methods.visitEnd();
            if (sliceToArgs != null) {
                AnnotationVisitor slice = annotation.visitAnnotation("slice", SLICE);
                AnnotationVisitor from = slice.visitAnnotation("from", AT);
                from.visit("value", "HEAD");
                from.visitEnd();
                AnnotationVisitor to = slice.visitAnnotation("to", AT);
                to.visit("value", "CONSTANT");
                AnnotationVisitor toArgs = to.visitArray("args");
                sliceToArgs.forEach(argument -> toArgs.visit(null, argument));
                toArgs.visitEnd();
                to.visitEnd();
                slice.visitEnd();
            }
            AnnotationVisitor at = annotation.visitAnnotation("at", AT);
            at.visit("value", "CONSTANT");
            AnnotationVisitor argumentArray = at.visitArray("args");
            for (String argument : args) {
                argumentArray.visit(null, argument);
            }
            argumentArray.visitEnd();
            if (ordinal != null) {
                at.visit("ordinal", ordinal);
            }
            if (shift != null) {
                at.visitEnum("shift", "org/spongepowered/asm/mixin/injection/At$Shift", shift);
            }
            at.visitEnd();
            annotation.visitEnd();
        };
    }

    /** {@code @At("HEAD")} 上写 {@code args}：上游会忽略，本层带码拒绝。 */
    private static Consumer<MethodVisitor> injectAtHeadWithArgs(String target, List<String> args) {
        return visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(INJECT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, target);
            methods.visitEnd();
            AnnotationVisitor at = annotation.visitAnnotation("at", AT);
            at.visit("value", "HEAD");
            AnnotationVisitor argumentArray = at.visitArray("args");
            for (String argument : args) {
                argumentArray.visit(null, argument);
            }
            argumentArray.visitEnd();
            at.visitEnd();
            annotation.visitEnd();
        };
    }

    // ---------------------------------------------------------------- 跑引擎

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

    /** 目标方法改写后的指令文本，顺序保持业务顺序：{@code push 41} / {@code call owner.name desc}。 */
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
                } else if (insn instanceof IntInsnNode push) {
                    text.add("push " + push.operand);
                } else if (insn.getOpcode() >= 0) {
                    text.add("insn " + insn.getOpcode());
                }
            }
        }
        return text;
    }

    /** 处理器调用的下标；没有就 -1（指令文本带描述符，不能整串全等比较）。 */
    private static int indexOfHandler(List<String> landed) {
        String prefix = "call " + HOST.replace('.', '/') + ".mark";
        for (int index = 0; index < landed.size(); index++) {
            if (landed.get(index).startsWith(prefix)) {
                return index;
            }
        }
        return -1;
    }

    // ---------------------------------------------------------------- 用例

    @Test
    void landsBeforeTheConstantTheDiscriminatorSelects() {
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtConstant("mixed(I)I", List.of("intValue=7"), null, null, null)));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).get(0).site().contains("CONSTANT"),
                "台账要记明这条注入点是 CONSTANT：" + outcome.of(InjectionEngine.Status.APPLIED).get(0).site());

        List<String> landed = instructions(transformedHost(outcome), "mixed", "(I)I");
        int handler = indexOfHandler(landed);
        assertTrue(handler > 0, "落点处必须有处理器调用：" + landed);
        assertTrue(handler < landed.indexOf("push 7"),
                "处理器必须排在判别式选中的那条常量（push 7）之前：" + landed);
        assertTrue(handler > landed.indexOf("push 41"),
                "而 push 41 不是选中的那条，它必须留在处理器之前：" + landed);
    }

    @Test
    void shiftBeforeMovesTheLandingOneInstructionEarlier() {
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtConstant("mixed(I)I", List.of("intValue=41"), null, "BEFORE", null)));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        List<String> landed = instructions(transformedHost(outcome), "mixed", "(I)I");
        int handler = indexOfHandler(landed);
        assertTrue(handler > -1, "落点处必须有处理器调用：" + landed);
        assertTrue(handler < landed.indexOf("push 41"),
                "shift=BEFORE 把落点挪到常量之前那条指令（ILOAD）上，所以 push 41 仍在处理器之后：" + landed);
    }

    @Test
    void ordinalCountsOnlyMatchingInstructionSoTheSecondConstantIsTheTarget() {
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtConstant("twice(I)I", List.of("intValue=41"), 1, null, null)));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        List<String> landed = instructions(transformedHost(outcome), "twice", "(I)I");
        assertEquals(1, landed.stream().filter(text -> text.contains(".mark(I" + CALLBACK_INFO)).count(),
                "ordinal=1 只插第二处：" + landed);
        int second = landed.lastIndexOf("push 41");
        int handler = indexOfHandler(landed);
        assertTrue(handler > 0 && handler < second, "处理器要贴在第二处常量之前：" + landed);
        assertTrue(handler > landed.indexOf("push 41"), "第一处常量在处理器之前：" + landed);
    }

    @Test
    void sliceEndpointConstantBoundsTheSearchWindow() {
        // to 端点取「第一条 intValue=41」，查询 CONSTANT 也按 intValue=41：窗口内只剩第一处，
        // 因此两处同值常量里只该有一处被插。端点没生效的话这里会是两处。
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtConstant("twice(I)I", List.of("intValue=41"), null, null, List.of("intValue=41"))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        List<String> landed = instructions(transformedHost(outcome), "twice", "(I)I");
        assertEquals(1, landed.stream().filter(text -> text.contains(".mark(I" + CALLBACK_INFO)).count(),
                "slice.to 是 CONSTANT 端点，窗口外的第二处常量不该被插：" + landed);
        int handler = indexOfHandler(landed);
        assertTrue(handler > -1 && handler < landed.indexOf("push 41"),
                "端点收敛到第一处常量，处理器贴在它之前：" + landed);
    }

    @Test
    void missingDiscriminatorIsRefusedInsteadOfMatchingEverything() {
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtConstant("mixed(I)I", List.of(), null, null, null)));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(List.of("AT_CONSTANT_DISCRIMINATOR_MISSING"), codes(outcome), outcome.ledger().toString());
        assertTrue(outcome.transformedClasses().isEmpty(), "拒绝时不得产出改写后的字节");
    }

    @Test
    void twoDiscriminatorsAreRefusedLikeUpstream() {
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtConstant("mixed(I)I", List.of("intValue=41", "stringValue=old"), null, null, null)));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(List.of("CONSTANT_DISCRIMINATOR_CONFLICT"), codes(outcome), outcome.ledger().toString());
        assertTrue(outcome.transformedClasses().isEmpty(), "拒绝时不得产出改写后的字节");
    }

    @Test
    void expandZeroConditionsIsRefusedBecauseWeOnlyMatchExplicitConstantInstructions() {
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtConstant("mixed(I)I", List.of("intValue=0", "expandZeroConditions=LESS_THAN"), null, null,
                        null)));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(List.of("CONSTANT_ZERO_CONDITION_UNSUPPORTED"), codes(outcome), outcome.ledger().toString());
    }

    @Test
    void argsOnAHeadPointAreRecordedAsAGapNotRefused() {
        byte[] mixinBytes = mixin(new Handler_("mark", "(I" + CALLBACK_INFO + ")V",
                injectAtHeadWithArgs("mixed(I)I", List.of("intValue=41"))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(
                List.of(),
                codes(outcome),
                "HEAD 上的 args 是上游合法元素、我们没解释：这一档记缺口，不许进 REFUSED 桶");
        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        assertEquals("AT_ELEMENT_UNSUPPORTED", skipped.get(0).code(), outcome.ledger().toString());
        assertTrue(
                skipped.get(0).detail().contains("args"),
                "缺口行要指名是 args，否则读日志的人查不到是哪个元素：" + skipped.get(0).detail());
    }
}
