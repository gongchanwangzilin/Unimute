package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 访问裁决的三态：{@code ACCESSIBLE} / {@code WIDENED} / {@code NOT_ACCESSIBLE}。
 *
 * <p>这一层存在的理由：解析命中不等于能注入。{@code private} 成员上写 {@code @Inject}，
 * 解析得再对，运行期也是 {@code IllegalAccessError}。而 access widener 解析进来之后长期无人消费——
 * 「解析了但不生效」在报表上和「没解析」长得一样，所以这里把「放宽之后算不算能碰」钉成结论。
 */
class HostMemberAccessTest {

    private static final String OWNER = "net.minecraft.Thing";

    @Test
    void publicMemberNeedsNoWidening(@TempDir Path directory) throws IOException {
        HostClassIndex index = classWith(directory, Opcodes.ACC_PUBLIC, Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE);

        HostMemberAccess.AccessDecision decision =
                HostMemberAccess.decide(index, AccessWidenerView.empty(), OWNER, "open()V");

        assertEquals(HostMemberAccess.AccessVerdict.ACCESSIBLE, decision.verdict());
        assertTrue(decision.injectable());
    }

    @Test
    void privateMemberWidenedByAccessWidenerIsWidenedNotRefused(@TempDir Path directory) throws IOException {
        HostClassIndex index = classWith(directory, Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE, Opcodes.ACC_PRIVATE);
        AccessWidenerView wideners = AccessWidenerView.of(List.of(new UmIr.AccessWidener(
                "thing.accesswidener",
                List.of(new UmIr.AccessWidenerDeclaration(
                        UmIr.AccessModifier.ACCESSIBLE, UmIr.AccessTargetKind.METHOD, OWNER + "#hidden")))));

        HostMemberAccess.AccessDecision decision =
                HostMemberAccess.decide(index, wideners, OWNER, "hidden()V");

        assertEquals(
                HostMemberAccess.AccessVerdict.WIDENED,
                decision.verdict(),
                "这一档是「NOT_ACCESSIBLE 拒绝不成立」的证据，不是凑合能跑: " + decision.explanation());
        assertTrue(decision.explanation().contains("access widener"));
    }

    @Test
    void privateMemberWithoutWideningIsNotAccessibleAndSaysWhy(@TempDir Path directory) throws IOException {
        HostClassIndex index = classWith(directory, Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE, Opcodes.ACC_PRIVATE);

        HostMemberAccess.AccessDecision decision =
                HostMemberAccess.decide(index, AccessWidenerView.empty(), OWNER, "secret:Z");

        assertEquals(HostMemberAccess.AccessVerdict.NOT_ACCESSIBLE, decision.verdict());
        assertTrue(decision.explanation().contains("private"), decision.explanation());
        assertTrue(!decision.injectable());
    }

    @Test
    void widenedMemberNameMatchesEveryOverloadOfThatName(@TempDir Path directory) throws IOException {
        HostClassIndex index = classWith(directory, Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE, Opcodes.ACC_PRIVATE);
        AccessWidenerView wideners = AccessWidenerView.of(List.of(new UmIr.AccessWidener(
                "thing.accesswidener",
                List.of(new UmIr.AccessWidenerDeclaration(
                        UmIr.AccessModifier.ACCESSIBLE, UmIr.AccessTargetKind.METHOD, OWNER + "#hidden")))));

        assertEquals(
                HostMemberAccess.AccessVerdict.WIDENED,
                HostMemberAccess.decide(index, wideners, OWNER, "hidden(I)V").verdict(),
                "access widener 的成员目标不带描述符，一个名字放宽的是全部重载（与 Fabric 一致）");
    }

    private static HostClassIndex classWith(
            Path directory, int openAccess, int hiddenAccess, int fieldAccess) throws IOException {
        Path root = directory.resolve("classes");
        Files.createDirectories(root.resolve("net/minecraft"));
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "net/minecraft/Thing", null, "java/lang/Object", null);
        method(writer, "open", "()V", openAccess);
        method(writer, "hidden", "()V", hiddenAccess);
        method(writer, "hidden", "(I)V", hiddenAccess);
        FieldVisitor field = writer.visitField(fieldAccess, "secret", "Z", null, null);
        field.visitEnd();
        writer.visitEnd();
        Files.write(root.resolve("net/minecraft/Thing.class"), writer.toByteArray());
        return HostClassIndex.ofClassesDirectory(root);
    }

    private static void method(ClassWriter writer, String name, String descriptor, int access) {
        MethodVisitor visitor = writer.visitMethod(access, name, descriptor, null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        visitor.visitEnd();
    }
}
