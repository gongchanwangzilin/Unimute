package dev.unimute.inject;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 裸名展开的三态：按名字取全集（含 private 与 synthetic lambda 体）／类在但没有这个名字／类读不了。
 *
 * <p>这份判据 {@code @Inject} 一族与实参族共用（{@link BareNameExpansion}），所以用例钉在这里，
 * 两边谁改放宽都会被这两条打红。**不许按 access 收窄**：收窄会把注入静默挪到同名的公开方法上。
 */
class BareNameExpansionTest {

    private static byte[] host() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "bench/Host", null, "java/lang/Object", null);
        method(writer, "tick", "()V", Opcodes.ACC_PUBLIC);
        method(writer, "tick", "(I)V", Opcodes.ACC_PRIVATE);
        method(writer, "lambda$tick$0", "(Lbench/Host;)Ljava/util/function/Supplier;",
                Opcodes.ACC_PRIVATE | Opcodes.ACC_SYNTHETIC | Opcodes.ACC_STATIC);
        method(writer, "other", "()V", Opcodes.ACC_PUBLIC);
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static void method(ClassWriter writer, String name, String descriptor, int access) {
        MethodVisitor visitor = writer.visitMethod(access, name, descriptor, null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(1, 2);
        visitor.visitEnd();
    }

    @Test
    void everyOverloadOfTheNameIsExpandedIncludingThePrivateOne() {
        BareNameExpansion.Result result = BareNameExpansion.expand(host(), "tick");

        BareNameExpansion.Result.Expanded expanded = assertInstanceOf(BareNameExpansion.Result.Expanded.class, result);
        assertEquals(List.of("tick()V", "tick(I)V"), expanded.methods(),
                "按名字取全集：公开 tick()V 与 private tick(I)V 都要——用 ACC_PUBLIC 收窄会把注入静默挪到"
                        + "公开那条上，落点还在、台账还是 APPLIED，实际打在没人走的方法里");
    }

    @Test
    void aSyntheticLambdaBodyIsItsOwnNameAndIsNotFilteredOut() {
        BareNameExpansion.Result result = BareNameExpansion.expand(host(), "lambda$tick$0");

        BareNameExpansion.Result.Expanded expanded = assertInstanceOf(BareNameExpansion.Result.Expanded.class, result);
        assertEquals(List.of("lambda$tick$0(Lbench/Host;)Ljava/util/function/Supplier;"), expanded.methods(),
                "模组用裸名打 lambda 体是常见手法（@Redirect/@Inject 都见过），合成标志不许把它滤掉");
    }

    @Test
    void nameThatTheClassDoesNotDeclareIsAbsentWithTheCountWeChecked() {
        BareNameExpansion.Result result = BareNameExpansion.expand(host(), "jump");

        BareNameExpansion.Result.Absent absent = assertInstanceOf(BareNameExpansion.Result.Absent.class, result);
        assertEquals("bench/Host", absent.targetClass());
        assertEquals("jump", absent.name());
        assertEquals(4, absent.declaredMethods(), "理由里要能说出我们查过多少条方法，读的人才复核得了");
    }

    @Test
    void unreadableBytesAreUnresolvableNotAbsent() {
        BareNameExpansion.Result result = BareNameExpansion.expand(new byte[] {1, 2, 3}, "tick");

        BareNameExpansion.Result.Unresolvable unresolvable =
                assertInstanceOf(BareNameExpansion.Result.Unresolvable.class, result);
        assertTrue(unresolvable.reason().contains("读不了"), unresolvable.reason());
    }

    @Test
    void expandedResultRefusesToBeEmpty() {
        IllegalArgumentException thrown = assertThrows(IllegalArgumentException.class,
                () -> new BareNameExpansion.Result.Expanded("bench/Host", List.of()));

        assertTrue(thrown.getMessage().contains("零命中就是 Absent"), thrown.getMessage());
    }
}
