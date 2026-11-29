package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 只写成员名的注入目标（Mixin 允许这么写）必须落在三态之一，没有第四态。
 *
 * <p>以前裸名直接判 `MIXIN_TARGET_MEMBER_MALFORMED`，把 sodium / lithium / iris / create 这类主流模组的
 * 注入目标整件拒掉——而它们本来就是合法写法。这里的判据是：**名字在目标类的继承链上唯一即定**；
 * 同名多载才拒绝，且候选全列（不许取第一个）；一个都没有才谈得上「不存在」。
 *
 * <p>和「我没探到 ≠ 它不存在」同一个原则：**「我没要求你写描述符」也不等于「我无法确定」**。
 */
class JarInjectionTargetBareNameTest {

    @Test
    void bareNameThatMatchesExactlyOneMemberResolvesWithItsRealDescriptor(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V", "other:I"}, new String[0]));

        JarInjectionTargetRegistry.Resolution.Resolved resolved = resolved(registry.resolve("net/minecraft/Entity", "tick"));

        assertEquals("tick()V", resolved.member(), "唯一命中就把真实的 name+descriptor 带出去，不猜");
        assertEquals("net.minecraft.Entity", resolved.declaredBy());
    }

    @Test
    void bareFieldNameResolvesToo(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", "java/lang/Object", new String[0], new String[] {"count:I"}));

        assertEquals("count:I", resolved(registry.resolve("net/minecraft/Holder", "count")).member());
    }

    @Test
    void bareNameOnAnInterfaceDefaultMethodResolves(@TempDir Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/Tickable", "java/lang/Object", new String[] {"tick:()V"}, new String[0]);
        writeClass(classes, "net/minecraft/Entity", "java/lang/Object", new String[0], new String[0]);
        rewriteWithInterface(classes, "net/minecraft/Entity", "net/minecraft/Tickable");

        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
        JarInjectionTargetRegistry.Resolution.Resolved resolved =
                resolved(registry.resolve("net/minecraft/Entity", "tick"));

        assertEquals("tick()V", resolved.member());
        assertEquals("net.minecraft.Tickable", resolved.declaredBy(), "声明者是接口，接口必须在继承链上");
    }

    @Test
    void interfaceDefaultAndImplementorOverrideCountAsOneMemberNotTwo(@TempDir Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/Tickable", "java/lang/Object", new String[] {"tick:()V"}, new String[0]);
        // 实现类自己也声明了同签名方法（覆写）：这在字节码里是真的两条声明，但**逻辑上是一个成员**。
        writeClass(
                classes, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V"}, new String[0], "net/minecraft/Tickable");
        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));

        JarInjectionTargetRegistry.Resolution.Resolved resolved =
                resolved(registry.resolve("net/minecraft/Entity", "tick"));

        assertEquals("tick()V", resolved.member());
        assertEquals(
                "net.minecraft.Entity",
                resolved.declaredBy(),
                "两边都声明时落在目标类自己的声明上；把接口与覆写算成两个候选会让这条合法目标被误拒");
    }

    @Test
    void descriptorlessShapesFromRefmapAreNotMalformed(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V"}, new String[] {"flag:Z"}));

        assertEquals("tick()V", resolved(registry.resolve("net/minecraft/Entity", "tick()")).member(),
                "name() 是空参数表，不是畸形");
        assertEquals("tick()V", resolved(registry.resolve("net/minecraft/Entity", "tick:")).member(),
                "name: 是空字段描述符，不是畸形");
        assertEquals("flag:Z", resolved(registry.resolve("net/minecraft/Entity", "flag:")).member(),
                "空描述符的字段名要按名字唯一解析");
    }

    @Test
    void bareNameWithTwoOverloadsIsRefusedListingEveryCandidate(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Dup", "java/lang/Object", new String[] {"tick:()V", "tick:(I)V"}, new String[0]));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                unresolved(registry.resolve("net/minecraft/Dup", "tick"));

        assertTrue(
                unresolved.refusal().detail().contains("tick()V") && unresolved.refusal().detail().contains("tick(I)V"),
                "同名多载必须候选全列，不许取第一个: " + unresolved.refusal().detail());
        assertTrue(
                unresolved.refusal().detail().contains("2"),
                "要写出候选条数，才看得出这是歧义而不是缺失: " + unresolved.refusal().detail());
    }

    @Test
    void bareNameThatMatchesNothingIsNotReportedAsMalformed(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Entity", "java/lang/Object", new String[] {"tick:()V"}, new String[0]));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                unresolved(registry.resolve("net/minecraft/Entity", "nope"));

        assertTrue(
                !unresolved.refusal().detail().contains("不是合法的 name+descriptor"),
                "裸名是合法写法，结局不该是「形态不合法」: " + unresolved.refusal().detail());
    }

    private static JarInjectionTargetRegistry registry(Path directory, Path classes) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
    }

    private static Path classWith(
            Path directory, String name, String superName, String[] methods, String[] fields) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, name, superName, methods, fields);
        return classes;
    }

    private static JarInjectionTargetRegistry.Resolution.Resolved resolved(
            JarInjectionTargetRegistry.Resolution resolution) {
        return (JarInjectionTargetRegistry.Resolution.Resolved) resolution;
    }

    private static JarInjectionTargetRegistry.Resolution.Unresolved unresolved(
            JarInjectionTargetRegistry.Resolution resolution) {
        return (JarInjectionTargetRegistry.Resolution.Unresolved) resolution;
    }

    private static void writeClass(
            Path root, String name, String superName, String[] methods, String[] fields) throws IOException {
        writeClass(root, name, superName, methods, fields, null);
    }

    private static void rewriteWithInterface(Path root, String name, String declaredInterface) throws IOException {
        writeClass(root, name, "java/lang/Object", new String[0], new String[0], declaredInterface);
    }

    private static void writeClass(
            Path root,
            String name,
            String superName,
            String[] methods,
            String[] fields,
            String declaredInterface)
            throws IOException {
        ClassWriter writer = new ClassWriter(0);
        String[] interfaces = declaredInterface == null ? null : new String[] {declaredInterface};
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName, interfaces);
        for (String method : methods) {
            int separator = method.indexOf(':');
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, method.substring(0, separator), method.substring(separator + 1), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 1);
            visitor.visitEnd();
        }
        for (String field : fields) {
            int separator = field.indexOf(':');
            FieldVisitor visitor = writer.visitField(
                    Opcodes.ACC_PUBLIC, field.substring(0, separator), field.substring(separator + 1), null, null);
            visitor.visitEnd();
        }
        writer.visitEnd();
        Path target = root.resolve(name + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
