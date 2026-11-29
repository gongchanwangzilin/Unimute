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
 * 解析命中之上的第二问：这条目标能不能碰。
 *
 * <p>注册表以前只回答「有这个成员吗」。L4 拿到的 NOT_ACCESSIBLE 里有一部分其实是假阳性——
 * 成员是 private，但 access widener 已经把它放宽了。判定分散在预检之外就没法复核，
 * 所以放在解析结果上，让「这条拒绝在 AW 生效后不成立」成为一条可查的证据，而不是一句判断。
 */
class RegistryAccessVerdictTest {

    private static final String OWNER = "net.minecraft.Thing";

    @Test
    void privateMemberIsNotAccessibleWithoutAnyWidener(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, AccessWidenerView.empty());

        HostMemberAccess.AccessDecision decision =
                registry.accessOf(OWNER, "hidden()V").orElseThrow();

        assertEquals(HostMemberAccess.AccessVerdict.NOT_ACCESSIBLE, decision.verdict());
        assertTrue(decision.explanation().contains("private"), decision.explanation());
    }

    @Test
    void sameMemberBecomesWidenedOnceTheWidenerIsInTheRegistry(@TempDir Path directory) throws IOException {
        AccessWidenerView wideners = AccessWidenerView.of(List.of(new UmIr.AccessWidener(
                "thing.accesswidener",
                List.of(new UmIr.AccessWidenerDeclaration(
                        UmIr.AccessModifier.ACCESSIBLE, UmIr.AccessTargetKind.METHOD, OWNER + "#hidden")))));
        JarInjectionTargetRegistry registry = registry(directory, wideners);

        assertEquals(
                HostMemberAccess.AccessVerdict.WIDENED,
                registry.accessOf(OWNER, "hidden()V").orElseThrow().verdict(),
                "同一个成员、同一份索引，差别只在 AW——放开的主要差异必须落到裁决上，否则 AW 又是解析了不生效");
        assertTrue(registry.accessWideners()
                .widenedMember(UmIr.AccessTargetKind.METHOD, UmIr.AccessModifier.ACCESSIBLE, OWNER, "hidden"));
    }

    @Test
    void unresolvableTargetGetsNoAccessVerdictAtAll(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, AccessWidenerView.empty());

        assertTrue(
                registry.accessOf(OWNER, "missing()V").isEmpty(),
                "解析都没命中时不许给访问结论——否则一个不存在的成员会以 NOT_ACCESSIBLE 的形式被记成「不可访问」");
    }

    private static JarInjectionTargetRegistry registry(Path directory, AccessWidenerView wideners)
            throws IOException {
        Path root = directory.resolve("classes");
        Files.createDirectories(root.resolve("net/minecraft"));
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "net/minecraft/Thing", null, "java/lang/Object", null);
        method(writer, "open", "()V", Opcodes.ACC_PUBLIC);
        method(writer, "hidden", "()V", Opcodes.ACC_PRIVATE);
        FieldVisitor field = writer.visitField(Opcodes.ACC_PRIVATE, "secret", "Z", null, null);
        field.visitEnd();
        writer.visitEnd();
        Files.write(root.resolve("net/minecraft/Thing.class"), writer.toByteArray());
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(root), null, wideners);
    }

    private static void method(ClassWriter writer, String name, String descriptor, int access) {
        MethodVisitor visitor = writer.visitMethod(access, name, descriptor, null, null);
        visitor.visitCode();
        visitor.visitInsn(Opcodes.RETURN);
        visitor.visitMaxs(0, 1);
        visitor.visitEnd();
    }
}
