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
 * {@code @ModifyConstant} 整条链的用例：注解 → 计划 → 字节码 → 真的算对。
 *
 * <p>判据逐条对齐上游（{@code BeforeConstant.matchesConstantInsn}/{@code .find}、
 * {@code ModifyConstantInjector.invokeConstantHandler}、{@code RedirectInjector.injectAtInstanceOf}）：
 * 值判别式与按返回类型判别、{@code ordinal} 越界不静默、处理器形状与捕获位逐项核对、
 * {@code INSTANCEOF} 原地换成 {@code LDC 原类型 + 处理器}。
 *
 * <p>「真的算对」不靠读字节猜：把改写后的宿主与 Mixin 类一起定义出来，用反射调目标方法，
 * 断言它现在返回处理器的结果。<b>台账写 APPLIED 与字节码真的改了必须同时成立</b>。
 *
 * <p>夹具自带（{@code MixinFixture} 是冻结文件，不扩它）：这里需要的 {@code @Constant} 嵌套注解数组与
 * 处理器方法体，冻结夹具都没有。
 */
class ModifyConstantEngineTest {

    private static final String HOST = "bench.Host";
    private static final String MIXIN = "bench.ConstMixin";

    private static final String MODIFY_CONSTANT =
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;";
    private static final String CONSTANT = "Lorg/spongepowered/asm/mixin/injection/Constant;";

    // ---------------------------------------------------------------- 宿主类

    /**
     * {@code compute(int x) = x + 41}、{@code computeTwice(int x) = x + 41 + 41}、
     * {@code label() = "old"}、{@code isString(Object) = o instanceof String}。
     */
    private static byte[] host() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, HOST.replace('.', '/'), null, "java/lang/Object", null);
        method(writer, "<init>", "()V", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            body.visitInsn(Opcodes.RETURN);
        });
        method(writer, "compute", "(I)I", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ILOAD, 1);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitInsn(Opcodes.IRETURN);
        });
        method(writer, "computeTwice", "(I)I", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ILOAD, 1);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitIntInsn(Opcodes.BIPUSH, 41);
            body.visitInsn(Opcodes.IADD);
            body.visitInsn(Opcodes.IRETURN);
        });
        method(writer, "label", "()Ljava/lang/String;", Opcodes.ACC_PUBLIC, body -> {
            body.visitLdcInsn("old");
            body.visitInsn(Opcodes.ARETURN);
        });
        method(writer, "isString", "(Ljava/lang/Object;)Z", Opcodes.ACC_PUBLIC, body -> {
            body.visitVarInsn(Opcodes.ALOAD, 1);
            body.visitTypeInsn(Opcodes.INSTANCEOF, "java/lang/String");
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

    /** 一个处理器：名字、描述符、方法体、注解写法。 */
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

    /** {@code @ModifyConstant(method = target, constant = @Constant(<discriminator>))}。 */
    private static Consumer<MethodVisitor> modifyConstant(
            String target, Consumer<AnnotationVisitor> discriminator) {
        return visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(MODIFY_CONSTANT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, target);
            methods.visitEnd();
            AnnotationVisitor constants = annotation.visitArray("constant");
            AnnotationVisitor constant = constants.visitAnnotation(null, CONSTANT);
            discriminator.accept(constant);
            constant.visitEnd();
            constants.visitEnd();
            annotation.visitEnd();
        };
    }

    /** 不带 {@code constant} 元素的 {@code @ModifyConstant}：上游此时按处理器返回类型匹配。 */
    private static Consumer<MethodVisitor> modifyConstantWithoutDiscriminator(String target) {
        return visitor -> {
            AnnotationVisitor annotation = visitor.visitAnnotation(MODIFY_CONSTANT, true);
            AnnotationVisitor methods = annotation.visitArray("method");
            methods.visit(null, target);
            methods.visitEnd();
            annotation.visitEnd();
        };
    }

    private static Consumer<AnnotationVisitor> intValue(int value) {
        return constant -> constant.visit("intValue", value);
    }

    private static Consumer<AnnotationVisitor> stringValue(String value) {
        return constant -> constant.visit("stringValue", value);
    }

    private static Consumer<AnnotationVisitor> classValue(String internalName) {
        return constant -> constant.visit("classValue", Type.getObjectType(internalName));
    }

    private static Consumer<AnnotationVisitor> ordinalOf(int value) {
        return constant -> constant.visit("ordinal", value);
    }

    private static Consumer<MethodVisitor> returningInt(int value) {
        return body -> {
            body.visitLdcInsn(value);
            body.visitInsn(Opcodes.IRETURN);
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

    /** 目标方法改写后的指令文本，用于断言「落点处真的换成了处理器调用」。 */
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

    // ---------------------------------------------------------------- 用例

    @Test
    void intConstantIsReplacedAndTheMethodReallyReturnsTheHandlerResult() throws Exception {
        byte[] mixinBytes = mixin(List.of(new Handler_("doubleIt", "(I)I", body -> {
            body.visitVarInsn(Opcodes.ILOAD, 0);
            body.visitInsn(Opcodes.ICONST_2);
            body.visitInsn(Opcodes.IMUL);
            body.visitInsn(Opcodes.IRETURN);
        }, modifyConstant("compute(I)I", intValue(41)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        InjectionEngine.LedgerEntry entry = outcome.of(InjectionEngine.Status.APPLIED).get(0);
        assertEquals("MODIFY_CONSTANT", entry.kind());
        assertTrue(entry.site().contains("@INT=41"), entry.site());
        assertTrue(entry.detail().contains("ConstantTransform"), entry.detail());

        byte[] transformed = transformedHost(outcome);
        List<String> landed = instructions(transformed, "compute", "(I)I");
        assertTrue(landed.stream().anyMatch(text -> text.contains(".doubleIt(I)I")),
                "落点处必须有处理器调用：" + landed);

        Object host = instantiate(transformed, mixinBytes);
        Method compute = host.getClass().getMethod("compute", int.class);
        assertEquals(83, compute.invoke(host, 1), "常量 41 被换成 82，方法返回值必须是 1 + 82");
    }

    @Test
    void stringConstantIsPassedToTheHandlerAtTheSameSpot() {
        byte[] mixinBytes = mixin(List.of(new Handler_("relabel", "(Ljava/lang/String;)Ljava/lang/String;", body -> {
            body.visitVarInsn(Opcodes.ALOAD, 0);
            body.visitInsn(Opcodes.ARETURN);
        }, modifyConstant("label()Ljava/lang/String;", stringValue("old")))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        List<String> landed = instructions(transformedHost(outcome), "label", "()Ljava/lang/String;");
        assertTrue(landed.contains("ldc old"), "原来那条 LDC 保留成处理器的实参：" + landed);
        assertTrue(landed.stream().anyMatch(text -> text.contains(".relabel(Ljava/lang/String;)")), landed.toString());
    }

    @Test
    void classValueReplacesInstanceOfWithTheHandlerCall() {
        byte[] mixinBytes = mixin(List.of(new Handler_("guard",
                "(Ljava/lang/Object;Ljava/lang/Class;)Z",
                body -> {
                    body.visitVarInsn(Opcodes.ALOAD, 1);
                    body.visitVarInsn(Opcodes.ALOAD, 0);
                    body.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/Class", "isInstance",
                            "(Ljava/lang/Object;)Z", false);
                    body.visitInsn(Opcodes.IRETURN);
                },
                modifyConstant("isString(Ljava/lang/Object;)Z", classValue("java/lang/String")))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        List<String> landed = instructions(transformedHost(outcome), "isString", "(Ljava/lang/Object;)Z");
        assertTrue(landed.stream().noneMatch(text -> text.startsWith("type ")),
                "INSTANCEOF 必须被整条换掉：" + landed);
        assertTrue(landed.stream().anyMatch(text -> text.startsWith("ldc ") && text.contains("String")),
                "原类型要以类常量形式压栈：" + landed);
        assertTrue(landed.stream().anyMatch(text -> text.contains(".guard(Ljava/lang/Object;Ljava/lang/Class;)Z")),
                landed.toString());
    }

    @Test
    void handlerWhoseFirstParameterIsNotTheConstantTypeIsRefused() {
        byte[] mixinBytes = mixin(List.of(new Handler_("wrong", "(J)I",
                returningInt(0), modifyConstant("compute(I)I", intValue(41)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(List.of("CONSTANT_HANDLER_SHAPE_UNSUPPORTED"), codes(outcome), outcome.ledger().toString());
        assertTrue(outcome.transformedClasses().isEmpty(), "拒绝时不许返回半成品字节");
    }

    @Test
    void capturedParameterThatIsNotTheTargetParameterPrefixIsRefused() {
        byte[] mixinBytes = mixin(List.of(new Handler_("captures", "(IJ)I",
                returningInt(0), modifyConstant("compute(I)I", intValue(41)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(List.of("CONSTANT_HANDLER_CAPTURE_MISMATCH"), codes(outcome), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).get(0).detail().contains("J"),
                "拒绝理由要写出实际形参与期望形参：" + outcome.of(InjectionEngine.Status.REFUSED).get(0).detail());
    }

    @Test
    void ordinalOutOfRangeIsSkippedWithItsReasonAndTheOtherHandlersStillLand() {
        byte[] mixinBytes = mixin(List.of(
                new Handler_("third", "(I)I", returningInt(0), modifyConstant("computeTwice(I)I", ordinalOf(5))),
                new Handler_("single", "(I)I", returningInt(7), modifyConstant("compute(I)I", intValue(41)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);

        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED).stream()
                .filter(entry -> entry.targetMember().contains("computeTwice"))
                .toList();
        assertEquals(1, skipped.size(), "ordinal 越界这一轮零命中，必须落一条 SKIPPED，不许静默消失："
                + outcome.ledger());
        String detail = skipped.get(0).detail();
        assertTrue(detail.contains("命中 2 处"), "理由要写出这条方法里实际有几处匹配：" + detail);
        assertTrue(detail.contains("ordinal=5"), "理由要写出声明的 ordinal：" + detail);
        assertEquals(List.of(), codes(outcome),
                "上游 InjectionPointData 把 ordinal 越界当成「这一轮零命中」，由 require/expect 决定后果"
                        + "（require 缺省 0 = 放行），所以这不是拒绝：" + outcome.ledger());
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(),
                "同一份 Mixin 里另一条合法的 @ModifyConstant 必须照常落地，不许被越界那条连坐："
                        + outcome.ledger());
        assertEquals(0, outcome.of(InjectionEngine.Status.REFUSED).size(), outcome.ledger().toString());
    }

    @Test
    void ordinalPicksOnlyTheRequestedOccurrence() {
        byte[] mixinBytes = mixin(List.of(new Handler_("second", "(I)I",
                returningInt(0), modifyConstant("computeTwice(I)I", ordinalOf(1)))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).get(0).site().contains("@BY_TYPE=I ordinal=1"),
                outcome.of(InjectionEngine.Status.APPLIED).get(0).site());
        List<String> landed = instructions(transformedHost(outcome), "computeTwice", "(I)I");
        assertEquals(1, landed.stream().filter(text -> text.contains(".second(I)I")).count(),
                "只改 ordinal 指的那一处：" + landed);
        assertEquals(2, landed.stream().filter(text -> text.equals("insn 96")).count(),
                "另一处常量与它们的两条 IADD 都还在：" + landed);
    }

    @Test
    void zeroMatchIsToleratedWhenNoRequireIsDeclared() {
        InjectionEngine.Outcome outcome = apply(mixin(List.of(new Handler_("noMatch", "(I)I",
                returningInt(0), modifyConstant("compute(I)I", intValue(99))))));

        assertEquals(1, outcome.of(InjectionEngine.Status.SKIPPED).size(), outcome.ledger().toString());
        InjectionEngine.LedgerEntry skipped = outcome.of(InjectionEngine.Status.SKIPPED).get(0);
        assertEquals(
                "AT_TARGET_ABSENT_IN_METHOD",
                skipped.code(),
                "宽容放行是「不拒」，不是「不记」：这一处没做，必须带自己的码进台账");
        assertTrue(
                outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "宽容的另一半是「不拒」，拒绝桶必须为空: " + outcome.ledger());
        assertTrue(skipped.detail().contains("零匹配"), skipped.detail());
        assertTrue(outcome.transformedClasses().isEmpty(), "零匹配的类不该产出一份「改过」的字节");
    }

    @Test
    void missingConstantElementMatchesByHandlerReturnType() {
        byte[] mixinBytes = mixin(List.of(new Handler_("anyInt", "(I)I", body -> {
            body.visitVarInsn(Opcodes.ILOAD, 0);
            body.visitInsn(Opcodes.ICONST_2);
            body.visitInsn(Opcodes.IMUL);
            body.visitInsn(Opcodes.IRETURN);
        }, modifyConstantWithoutDiscriminator("compute(I)I"))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.APPLIED).get(0).site().contains("@BY_TYPE=I"),
                outcome.of(InjectionEngine.Status.APPLIED).get(0).site());
    }

    @Test
    void twoDiscriminatorsInOneConstantAreRefusedLikeUpstream() {
        byte[] mixinBytes = mixin(List.of(new Handler_("conflict", "(I)I",
                returningInt(0), modifyConstant("compute(I)I", annotation -> {
                    annotation.visit("intValue", 41);
                    annotation.visit("longValue", 41L);
                }))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(List.of("CONSTANT_DISCRIMINATOR_CONFLICT"), codes(outcome), outcome.ledger().toString());
        assertFalse(outcome.complete(), "解析期拒绝也必须出现在台账里");
    }

    @Test
    void unreadableDiscriminatorValueIsRecordedAsAGapNotRefused() {
        byte[] mixinBytes = mixin(List.of(new Handler_("odd", "(I)I",
                returningInt(0), modifyConstant("compute(I)I", annotation -> annotation.visit("intValue", "41")))));

        InjectionEngine.Outcome outcome = apply(mixinBytes);
        assertEquals(
                List.of(),
                codes(outcome),
                "读不懂的 intValue 是上游合法元素、我们没解释：这一档记缺口，不许进 REFUSED 桶");
        List<InjectionEngine.LedgerEntry> skipped = outcome.of(InjectionEngine.Status.SKIPPED);
        assertEquals(1, skipped.size(), outcome.ledger().toString());
        assertEquals("ELEMENT_UNSUPPORTED", skipped.get(0).code(), outcome.ledger().toString());
        assertTrue(
                skipped.get(0).detail().contains("intValue"),
                "缺口行要指名是哪个元素，否则读日志的人查不到差在哪：" + skipped.get(0).detail());
    }

    /** 把宿主与 Mixin 一起定义出来，让改写的调用在运行期真的解析得到。 */
    private static Object instantiate(byte[] hostBytes, byte[] mixinBytes) throws Exception {
        ClassLoader loader = new ClassLoader(ModifyConstantEngineTest.class.getClassLoader()) {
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
        return type.getDeclaredConstructor().newInstance();
    }
}
