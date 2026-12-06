package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.injectAt.TransformFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「字节码验不过」这件事有两个方向，归因不许混：输入的类字节本来就装不上，是我们的改写写坏了，还是
 * 我们根本判不了？
 *
 * <p>此前只有一个码 {@code INJECT_OUTPUT_BYTECODE_INVALID}，人话是「我们的改写让字节通不过校验器」。
 * 目标类的原始字节自己就栈不平衡时，改写后的字节照样挂在同一个方法上失败，于是那句话把制品自己的错误
 * 写成了加载器的错——玩家会去骂我们，而模组作者会说不是他的问题，两边都输。
 *
 * <p>两条用例唯一变量是「输入字节是否合法」：坏的走 {@link LedgerCodes#INJECT_INPUT_BYTECODE_INVALID}
 * 且一条字节码都不交回去；好的仍走原来的 {@code APPLIED}，不许被这次改动碰到。
 */
class BrokenInputAttributionTest {

    private static final String HOST_CLASS = "bench.Host";
    private static final String MIXIN_CLASS = "com.example.mixin.TickMixin";

    private static InjectionEngine.MixinSource mixin() {
        return new InjectionEngine.MixinSource(MIXIN_CLASS,
                MixinFixture.of(MIXIN_CLASS).targets(HOST_CLASS)
                        .handler("onTick", "()V", Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                MixinFixture.INJECT, elements -> elements.selectors("tick()V").at("HEAD"))
                        .build());
    }

    /** 形参要一个 {@code int}，方法体一个都不压：栈不平衡，这份类交给 JVM 之前就装不上。 */
    private static byte[] unbalancedHost() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                HOST_CLASS.replace('.', '/'), null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        method.visitCode();
        method.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/String", "valueOf", "(I)Ljava/lang/String;", false);
        method.visitInsn(Opcodes.POP);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    @Test
    void unbalancedHostIsRefusedAsModDefectAndNoBytesGoBack() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(mixin()),
                Map.of(HOST_CLASS.replace('.', '/'), unbalancedHost()));

        List<InjectionEngine.LedgerEntry> refused = outcome.of(InjectionEngine.Status.REFUSED);
        assertEquals(1, refused.size(), outcome.ledger().toString());
        assertEquals(LedgerCodes.INJECT_INPUT_BYTECODE_INVALID, refused.get(0).code(),
                "输入自己栈不平要归制品，不许写成我们的改写坏了：" + outcome.ledger());
        assertFalse(outcome.transformedClasses().containsKey(HOST_CLASS.replace('.', '/')),
                "这份类装不上，改写后的字节一条都不许交回去：" + outcome.transformedClasses().keySet());
        assertTrue(refused.get(0).detail().contains("原始字节本身就通不过校验器"),
                "理由要让人读懂是谁的问题：" + refused.get(0).detail());
    }

    @Test
    void balancedHostStillLandsAsApplied() {
        InjectionEngine.Outcome outcome = InjectionEngine.apply(
                List.of(mixin()),
                Map.of(HOST_CLASS.replace('.', '/'),
                        TransformFixtures.host("tick", "()V", TransformFixtures.EMPTY_VOID)));

        assertEquals(1, outcome.of(InjectionEngine.Status.APPLIED).size(), outcome.ledger().toString());
        assertTrue(outcome.of(InjectionEngine.Status.REFUSED).isEmpty(),
                "输入合法时这条新判据一个字都不许说：" + outcome.ledger());
        assertTrue(outcome.transformedClasses().containsKey(HOST_CLASS.replace('.', '/')));
    }
}
