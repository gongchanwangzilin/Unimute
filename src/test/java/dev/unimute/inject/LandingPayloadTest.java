package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 归一的判据：同一份注入的两次编译产物 → 等价；差一个操作数 → 不等价；看不见真正执行的代码 → 判不了。
 *
 * <p>三条用例是这一层的全部承诺。少一条都会出具体的祸：只有「等价」那条，判据可以永远是常量
 * {@code true}；只有「不等价」那条，往双加载器上跑就是把同一处注入拒掉；没有「判不了」那条，
 * lambda 载荷会被静默当成相等（两条不同的 lambda 指令序列相同），那比拒绝更贵。
 */
class LandingPayloadTest {

    private static final String CLASS = "bench/PayloadMixin";
    private static final String SINK = "bench/Sink";
    private static final String MEMBER = "gate(L" + SINK + ";)V";

    /**
     * 造一个只含 {@code gate} 的 Mixin 类。
     *
     * @param slot     {@code ALOAD} 用的局部变量槽号：同一份源码两次编译可能分配出不同槽号
     * @param constant {@code LDC} 的字符串常量：同时决定常量池里的池项顺序（先出现的池项号更小）
     * @param line     行号：调试信息，不许参与比较
     */
    private static byte[] payload(int slot, String constant, int line, Consumer<MethodVisitor> tail) {
        return payload(slot, constant, line, null, tail);
    }

    /**
     * 同上，另带一个与 {@code gate} 无关的方法。
     *
     * <p>{@code noise} 里的常量先进常量池，于是 {@code gate} 里同一个 {@code LDC} 的池项编号会不一样——
     * 「常量池顺序不影响等价」这条判据就靠它来钉，而不是靠两行一模一样的构造。
     */
    private static byte[] payload(int slot, String constant, int line, String noise, Consumer<MethodVisitor> tail) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, CLASS, null, "java/lang/Object", null);
        if (noise != null) {
            MethodVisitor spare = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "noise", "()V", null, null);
            spare.visitCode();
            spare.visitLdcInsn(noise);
            spare.visitInsn(Opcodes.POP);
            spare.visitInsn(Opcodes.RETURN);
            spare.visitMaxs(1, 0);
            spare.visitEnd();
        }
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "gate", "(" + Type.getObjectType(SINK) + ")V", null, null);
        method.visitCode();
        method.visitLineNumber(line, new org.objectweb.asm.Label());
        method.visitVarInsn(Opcodes.ALOAD, slot);
        method.visitLdcInsn(constant);
        method.visitInsn(Opcodes.POP);
        method.visitInsn(Opcodes.POP);
        tail.accept(method);
        method.visitMaxs(2, 3);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Consumer<MethodVisitor> returns() {
        return method -> method.visitInsn(Opcodes.RETURN);
    }

    @Test
    void sameInjectionFromTwoCompilationsIsEquivalent() {
        // 两次编译的差异都来自编译产物：槽号 2 vs 1、常量池顺序（不同常量先进池）、行号 7 vs 91。
        byte[] first = payload(2, "alpha", 7, returns());
        byte[] second = payload(1, "alpha", 91, returns());

        LandingPayload.Verdict verdict = LandingPayload.compare(first, MEMBER, second, MEMBER);

        LandingPayload.Equivalent equivalent = assertInstanceOf(LandingPayload.Equivalent.class, verdict,
                "同一份注入的两次编译产物必须判等价，否则双加载器上同一处注入会被当成两件事拒掉: " + verdict);
        assertEquals(5, equivalent.instructions(), "归一化后应当只剩真正有语义的 5 条指令");
    }

    @Test
    void constantPoolOrderDoesNotMakePayloadsDifferent() {
        // 第二份字节里多一个方法、多一个常量，"alpha" 的池项编号因此和第一份不同；gate 的指令序列没变。
        byte[] first = payload(0, "alpha", 1, returns());
        byte[] second = payload(0, "alpha", 1, "zeta", returns());
        assertTrue(second.length > first.length, "带 noise 的那份字节必须真的不一样，否则这条用例什么也没钉");

        LandingPayload.Instructions firstSteps = (LandingPayload.Instructions) LandingPayload.normalize(first, MEMBER);
        LandingPayload.Instructions secondSteps = (LandingPayload.Instructions) LandingPayload.normalize(second, MEMBER);
        assertEquals(firstSteps.steps(), secondSteps.steps(), "同一段代码在两个池布局下必须归一化成同一份序列");

        assertInstanceOf(LandingPayload.Equivalent.class,
                LandingPayload.compare(first, MEMBER, second, MEMBER), "池项顺序不得进入等价判据");
    }

    @Test
    void payloadDifferingByOneOperandIsNotEquivalent() {
        byte[] first = payload(0, "alpha", 1, returns());
        byte[] second = payload(0, "beta", 1, returns());

        LandingPayload.Different different = assertInstanceOf(LandingPayload.Different.class,
                LandingPayload.compare(first, MEMBER, second, MEMBER),
                "差一个常量操作数就不是等价——按注解签名相同判等价会在这里把两个不同的注入合成一个");
        assertTrue(different.reason().contains("第 2 条指令不同"), "理由要点名第一条不同的指令: " + different.reason());
        assertTrue(different.reason().contains("alpha") && different.reason().contains("beta"),
                "理由要把两边的操作数都贴出来，读的人不必再回去反编译: " + different.reason());
    }

    @Test
    void payloadDifferingOnlyByLengthIsNotEquivalent() {
        byte[] shortOne = payload(0, "alpha", 1, returns());
        byte[] longer = payload(0, "alpha", 1, method -> {
            method.visitInsn(Opcodes.NOP);
            method.visitInsn(Opcodes.RETURN);
        });

        LandingPayload.Different different = assertInstanceOf(LandingPayload.Different.class,
                LandingPayload.compare(shortOne, MEMBER, longer, MEMBER), "多一条指令就不是等价");
        assertTrue(different.reason().contains("归一化后分别是 5 / 6 条指令"),
                "理由要把两边的长度都贴出来，读的人不必自己数: " + different.reason());
    }

    @Test
    void strictPrefixCountsAsDifferentLengths() {
        // 纯长度差（一方是另一方的严格前缀）：分歧点不在共同前缀里，走的是条数那一支。
        LandingPayload.Verdict verdict = LandingPayload.compare(
                new LandingPayload.Instructions(List.of("RETURN")),
                new LandingPayload.Instructions(List.of("RETURN", "NOP")));

        LandingPayload.Different different = assertInstanceOf(LandingPayload.Different.class, verdict,
                "条数不同就是不同，哪怕共同前缀一模一样");
        assertTrue(different.reason().contains("指令条数不同"), "这一支要写清是条数不同: " + different.reason());
    }

    @Test
    void lambdaPayloadIsUndecidableNotEquivalent() {
        // javac 给 lambda 产出的是 invokedynamic：真正会跑的是引导方法引用的那个方法体，这里看不到。
        byte[] lambda = lambdaPayload();
        byte[] plain = payload(0, "alpha", 1, returns());

        LandingPayload.Verdict verdict = LandingPayload.compare(lambda, MEMBER, plain, MEMBER);

        LandingPayload.Undecidable undecidable = assertInstanceOf(LandingPayload.Undecidable.class, verdict,
                "载荷里有 invokedynamic 时不许猜：猜成等价会静默合并两条不同的注入: " + verdict);
        assertTrue(undecidable.reason().contains("invokedynamic"), "理由要点名是哪一种形态: " + undecidable.reason());
    }

    @Test
    void missingHandlerBodyIsUndecidable() {
        byte[] bytes = payload(0, "alpha", 1, returns());

        LandingPayload.Unreadable absent = assertInstanceOf(LandingPayload.Unreadable.class,
                LandingPayload.normalize(bytes, "absent(L" + SINK + ";)V"), "类里没有这个方法时不许当成空载荷");
        assertTrue(absent.reason().contains("没有方法"), absent.reason());

        LandingPayload.Unreadable noClass = assertInstanceOf(LandingPayload.Unreadable.class,
                LandingPayload.normalize(null, MEMBER), "没有字节码时不许当成空载荷");
        assertTrue(noClass.reason().contains("没有这个 Mixin 类的字节码"), noClass.reason());

        // 比一次的时候，这一侧取不到就折成「判不了」，不许拿另一侧去猜等价。
        assertInstanceOf(LandingPayload.Undecidable.class, LandingPayload.compare(absent, LandingPayload.normalize(bytes, MEMBER)),
                "一侧取不到时结局只能是判不了");
    }

    @Test
    void unreadableBytesAreUndecidable() {
        LandingPayload.Normalized normalized = LandingPayload.normalize(new byte[] {1, 2, 3}, MEMBER);

        assertInstanceOf(LandingPayload.Unreadable.class, normalized, "读不出来的字节不许当成「空载荷，所以等价」");
        assertTrue(((LandingPayload.Unreadable) normalized).reason().contains("读不出来"));
    }

    @Test
    void normalizedStepsAreStableAcrossRuns() {
        byte[] bytes = payload(0, "alpha", 1, returns());
        LandingPayload.Instructions first = (LandingPayload.Instructions) LandingPayload.normalize(bytes, MEMBER);
        LandingPayload.Instructions second = (LandingPayload.Instructions) LandingPayload.normalize(bytes, MEMBER);

        assertEquals(first.steps(), second.steps(), "归一化必须是纯函数：同一份字节两次跑出同一份序列");
        assertEquals(List.of("ALOAD v0", "LDC string \"alpha\"", "POP", "POP", "RETURN"), first.steps(),
                "指令文本是「操作码 + 归一化操作数」，槽号与常量值都在里面，偏移/行号不在");
    }

    private static byte[] lambdaPayload() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, CLASS, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "gate", "(" + Type.getObjectType(SINK) + ")V", null, null);
        method.visitCode();
        Handle bootstrap = new Handle(
                Opcodes.H_INVOKESTATIC,
                "java/lang/invoke/LambdaMetafactory",
                "metafactory",
                "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                        + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
                        + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                false);
        Handle body = new Handle(Opcodes.H_INVOKESTATIC, CLASS, "lambda$gate$0", "()V", false);
        method.visitInvokeDynamicInsn(
                "run", "()Ljava/lang/Runnable;", bootstrap, Type.getType("()V"), body, Type.getType("()V"));
        method.visitInsn(Opcodes.POP);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(1, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
