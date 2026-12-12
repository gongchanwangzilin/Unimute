package dev.unimute.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Refusals;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 计划期合并：代码相同 → 一条；代码不同 → 原样留着；算不出 → 带码停下。
 *
 * <p>第三条用例是**证伪**：只差一个操作数绝不许合并。缺它，「等价就合并」这条判据完全可能是恒真的
 * （任何两条都合并），而正例仍然全绿。
 */
class InjectionMergeTest {

    private static final String LANDING = "bench.Host#run()V|INVOKE|Lbench/Sink;mix()V|整方法";

    private static byte[] mixin(String internalName, Consumer<MethodVisitor> body) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName.replace('.', '/'), null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "gate", "()V", null, null);
        method.visitCode();
        body.accept(method);
        method.visitMaxs(2, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Consumer<MethodVisitor> body(int first, int second) {
        return method -> {
            method.visitLdcInsn(first);
            method.visitInsn(Opcodes.POP);
            method.visitLdcInsn(second);
            method.visitInsn(Opcodes.POP);
            method.visitInsn(Opcodes.RETURN);
        };
    }

    private static InjectionMerge.Candidate candidate(String owner, byte[] bytes) {
        return new InjectionMerge.Candidate(LANDING, owner, bytes, "gate()V");
    }

    @Test
    void sameCodeMergesIntoOneEntryAndSaysWhichTwo() {
        InjectionMerge.Outcome outcome = InjectionMerge.merge(List.of(
                candidate("bench.FirstMixin#gate()V", mixin("bench.FirstMixin", body(7, 8))),
                candidate("bench.SecondMixin#gate()V", mixin("bench.SecondMixin", body(7, 8)))));

        assertEquals(1, outcome.survivors().size(),
                "合并之后清单里只该留一条——这是「合并前后条目数」的读数（2 → 1）: " + outcome.ledger());
        assertEquals(1, outcome.dropped(), "台账要有一条「合并自」，否则下游看不出为什么少了一条");
        assertTrue(outcome.ledger().get(0).contains("合并自 bench.FirstMixin#gate()V 与 bench.SecondMixin#gate()V"),
                "台账要点名合并自哪两条: " + outcome.ledger());
        assertTrue(outcome.incomparable().isEmpty(), "等价合并不该产缺口码: " + outcome.incomparable());
    }

    @Test
    void differentCodeIsKeptForTheInjectionLayerToSettle() {
        InjectionMerge.Outcome outcome = InjectionMerge.merge(List.of(
                candidate("bench.FirstMixin#gate()V", mixin("bench.FirstMixin", body(7, 8))),
                candidate("bench.SecondMixin#gate()V", mixin("bench.SecondMixin", body(7, 9)))));

        assertEquals(2, outcome.survivors().size(),
                "不同不是计划期能下结论的事：两条都留着，交给注入层处置");
        assertEquals(0, outcome.dropped(), "不同不该产合并行: " + outcome.ledger());
        assertTrue(outcome.incomparable().isEmpty(), "不同也不该产缺口码——那是把冲突当成我们算不出来");
    }

    @Test
    void falsificationOneOperandApartIsNeverMerged() {
        InjectionMerge.Outcome outcome = InjectionMerge.merge(List.of(
                candidate("bench.FirstMixin#gate()V", mixin("bench.FirstMixin", body(7, 8))),
                candidate("bench.SecondMixin#gate()V", mixin("bench.SecondMixin", body(8, 8)))));

        assertTrue(outcome.ledger().isEmpty(),
                "只差一个操作数被判成同一段代码 = 把两条不同的注入合成一条，这是本判据最不能犯的错: "
                        + outcome.ledger());
        assertEquals(2, outcome.survivors().size());
    }

    @Test
    void uncomputablePayloadStopsWithItsCodeAndTheFirstReason() {
        Consumer<MethodVisitor> lambda = method -> {
            Handle bootstrap = new Handle(
                    Opcodes.H_INVOKESTATIC, "java/lang/invoke/LambdaMetafactory", "metafactory",
                    "(Ljava/lang/invoke/MethodHandles$Lookup;Ljava/lang/String;Ljava/lang/invoke/MethodType;"
                            + "Ljava/lang/invoke/MethodType;Ljava/lang/invoke/MethodHandle;"
                            + "Ljava/lang/invoke/MethodType;)Ljava/lang/invoke/CallSite;",
                    false);
            Handle body = new Handle(Opcodes.H_INVOKESTATIC, "bench.SecondMixin", "lambda$gate$0", "()V", false);
            method.visitInvokeDynamicInsn("run", "()Ljava/lang/Runnable;", bootstrap,
                    Type.getType("()V"), body, Type.getType("()V"));
            method.visitInsn(Opcodes.POP);
            method.visitInsn(Opcodes.RETURN);
        };

        InjectionMerge.Outcome outcome = InjectionMerge.merge(List.of(
                candidate("bench.FirstMixin#gate()V", mixin("bench.FirstMixin", body(7, 8))),
                candidate("bench.SecondMixin#gate()V", mixin("bench.SecondMixin", lambda))));

        assertEquals(1, outcome.incomparable().size(), "算不出来要留一条缺口事实: " + outcome.ledger());
        InjectionMerge.Incomparable incomparable = outcome.incomparable().get(0);
        assertEquals(Refusals.PLAN_INJECTION_INCOMPARABLE, incomparable.code(),
                "码必须是登记过的那一枚（LOADER_DEFECT 一侧），不是裸串也不是冲突码");
        assertTrue(incomparable.reason().contains("invokedynamic"),
                "理由要点名比较器缺的是哪一样可比数据: " + incomparable.reason());
        assertEquals(2, outcome.survivors().size(), "算不出来时不许合并——两条都留着，由带码拒绝收场");
    }
}
