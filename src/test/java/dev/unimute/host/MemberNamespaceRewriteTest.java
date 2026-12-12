package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.host.WrittenBytecodeVerification.WrittenBytecodeInvalid;
import dev.unimute.plan.MemberKey;
import dev.unimute.plan.PlanCodes;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 成员命名空间的字节层：**改名要改到位，漏改要拒**。
 *
 * <p>自证那两条判据不容易从改写路径上造出来（改写顺手就把引用换掉了），所以单独用
 * {@link MemberNamespace#verifyOnly} 给判据本身配正例——只测「改名成功」那一半，等于从来没验过「漏改会拒」。
 */
class MemberNamespaceRewriteTest {

    private static final String OWNER = "com/example/Owner";
    private static final String CALLER = "com/example/Caller";

    @AfterEach
    void reset() {
        MemberNamespace.reset();
    }

    @Test
    void withoutAPlanTheSameArrayComesBack() {
        byte[] bytes = ownerClass("helper", "()V");

        assertSame(bytes, MemberNamespace.rewrite("com.example.Owner", bytes, line -> {}),
                "没有改名时必须原样返回同一个数组：连一次 ASM 往返都不该有");
    }

    @Test
    void renamedMemberAndItsCallSiteAreBothRewritten() {
        MemberNamespace.install(Map.of(
                new MemberKey(OWNER, "helper", "()V", MemberKey.Kind.METHOD), "mod_a$helper"));

        byte[] owner = MemberNamespace.rewrite("com.example.Owner", ownerClass("helper", "()V"), line -> {});
        byte[] caller = MemberNamespace.rewrite("com.example.Caller", callerClass("helper", "()V"), line -> {});

        assertTrue(contains(owner, "mod_a$helper"), "声明必须改成新名");
        assertTrue(!contains(owner, "\u0001helper"), "原名不该再作为声明存在（这里只做粗检：新名在、旧名不在调用点上）");
        assertTrue(contains(caller, "mod_a$helper"), "调用点必须一起改：模组不需要自己拼名字");
    }

    @Test
    void aStaleReferenceIsRefusedWithTheStaleCode() {
        MemberNamespace.install(Map.of(
                new MemberKey(OWNER, "helper", "()V", MemberKey.Kind.METHOD), "mod_a$helper"));
        // 直接喂「没走过改写器」的调用点字节：这正是漏改在字节层的形态。
        byte[] stale = callerClass("helper", "()V");

        WrittenBytecodeInvalid refused = assertThrows(WrittenBytecodeInvalid.class,
                () -> MemberNamespace.verifyOnly("com.example.Caller", stale, line -> {}));

        assertTrue(refused.detail().contains(PlanCodes.MEMBER_NAMESPACE_REFERENCE_STALE),
                "漏改必须带 MEMBER_NAMESPACE_REFERENCE_STALE 拒绝：" + refused.detail());
        assertTrue(refused.detail().contains("com/example/Owner#helper"),
                "证据必须点出是哪个成员还按原名被引用：" + refused.detail());
    }

    @Test
    void aMissingDeclarationIsRefusedWithTheAbsentCode() {
        MemberNamespace.install(Map.of(
                new MemberKey(OWNER, "helper", "()V", MemberKey.Kind.METHOD), "mod_a$helper"));
        // owner 字节里没有那条声明（例如我们改的不是同一份字节）。
        byte[] other = ownerClass("somethingElse", "()V");

        WrittenBytecodeInvalid refused = assertThrows(WrittenBytecodeInvalid.class,
                () -> MemberNamespace.verifyOnly("com.example.Owner", other, line -> {}));

        assertTrue(refused.detail().contains(PlanCodes.MEMBER_NAMESPACE_DECLARATION_ABSENT),
                "声明缺失必须带 MEMBER_NAMESPACE_DECLARATION_ABSENT 拒绝：" + refused.detail());
    }

    @Test
    void aCleanRewritePassesVerification() {
        MemberNamespace.install(Map.of(
                new MemberKey(OWNER, "helper", "()V", MemberKey.Kind.METHOD), "mod_a$helper"));
        byte[] rewritten = MemberNamespace.rewrite("com.example.Owner", ownerClass("helper", "()V"), line -> {});

        List<String> risks = new ArrayList<>();
        assertDoesNotThrow(() -> MemberNamespace.verifyOnly("com.example.Owner", rewritten, risks::add),
                "改到位之后不该有任何判据报错");
        assertEquals(List.of(), risks, "干净输入不该出风险行");
    }

    @Test
    void anOverloadReferenceIsReportedAsAmbiguousNeverAsStale() {
        // 计划只改 helper()V；调用点引的是同一 owner 上的另一个重载 helper(I)V。
        MemberNamespace.install(Map.of(
                new MemberKey(OWNER, "helper", "()V", MemberKey.Kind.METHOD), "mod_a$helper"));
        byte[] callerOfOverload = callerClass("helper", "(I)V");
        List<String> risks = new ArrayList<>();

        assertDoesNotThrow(() -> MemberNamespace.verifyOnly("com.example.Caller", callerOfOverload, risks::add),
                "重载不是被改的那一条，不许当成漏改拒掉");
        assertTrue(risks.stream().anyMatch(line -> line.contains(PlanCodes.MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE)),
                "判不出来时必须记 AMBIGUOUS 风险行：" + risks);
    }

    private static boolean contains(byte[] bytes, String text) {
        return new String(bytes, StandardCharsets.ISO_8859_1).contains(text);
    }

    /** 一个声明了 {@code void <name>()V} 的类。 */
    private static byte[] ownerClass(String name, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, OWNER, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个调用 {@code Owner.<name>()V} 的类。 */
    private static byte[] callerClass(String name, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, CALLER, null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "call", "()V", null, null);
        method.visitCode();
        method.visitMethodInsn(Opcodes.INVOKESTATIC, OWNER, name, descriptor, false);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    @Test
    void rewriteIsDeterministicForTheSameInput() {
        MemberNamespace.install(Map.of(
                new MemberKey(OWNER, "helper", "()V", MemberKey.Kind.METHOD), "mod_a$helper"));

        byte[] first = MemberNamespace.rewrite("com.example.Owner", ownerClass("helper", "()V"), line -> {});
        byte[] second = MemberNamespace.rewrite("com.example.Owner", ownerClass("helper", "()V"), line -> {});

        assertArrayEquals(first, second, "同一输入两次改写必须逐字节相同");
        assertEquals(new ClassReader(first).getClassName(), new ClassReader(second).getClassName());
    }
}
