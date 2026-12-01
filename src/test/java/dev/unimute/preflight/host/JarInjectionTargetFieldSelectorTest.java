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
import org.objectweb.asm.Opcodes;

/**
 * 字段选择器 {@code name:descriptor} 是 Mixin 的合法写法（真实 refmap 的字段条目就是它）。
 *
 * <p>两条判据各钉一侧：该放的真放（带描述符的字段选择器解出来，不是 MALFORMED），
 * 该拒的真拒（描述符空着的 {@code name:} 仍然判 MALFORMED，不许因为放宽字段形态就把它放过）。
 *
 * <p>为什么这条值得单独钉：正常 {@code @Accessor} 一旦被判 MALFORMED，归因表把它记成模组缺陷，
 * 于是「我们的形态判据不认这个写法」被写成「模组写坏了」——那是玩家去找模组作者也修不好的那种错。
 */
class JarInjectionTargetFieldSelectorTest {

    @Test
    void fieldSelectorWithDescriptorResolves(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", new String[0], new String[] {"count:I", "name:Ljava/lang/String;"}));

        JarInjectionTargetRegistry.Resolution.Resolved resolved =
                resolved(registry.resolve("net/minecraft/Holder", "count:I"));

        assertEquals("count:I", resolved.member(), "带描述符的字段选择器是合法形态，必须解出来");
        assertEquals("net.minecraft.Holder", resolved.declaredBy());
    }

    @Test
    void fieldSelectorWithObjectDescriptorResolves(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", new String[0], new String[] {"name:Ljava/lang/String;"}));

        assertEquals(
                "name:Ljava/lang/String;",
                resolved(registry.resolve("net/minecraft/Holder", "name:Ljava/lang/String;")).member());
    }

    @Test
    void fieldSelectorBehindAnOwnerPrefixResolves(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", new String[0], new String[] {"count:I"}));

        assertEquals(
                "count:I",
                resolved(registry.resolve("net/minecraft/Other", "net/minecraft/Holder;count:I")).member(),
                "前缀收窄声明者，成员形态仍按字段选择器判");
    }

    @Test
    void doubleColonIsStillMalformed(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", new String[0], new String[] {"count:I"}));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                unresolved(registry.resolve("net/minecraft/Holder", "count::I"));

        assertEquals("MIXIN_TARGET_MEMBER_MALFORMED", unresolved.refusal().code(),
                "两个冒号既不是字段选择器也不是裸名，放宽形态不能顺手把它放过");
    }

    @Test
    void nonTypeCharacterInDescriptorIsStillMalformed(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", new String[0], new String[] {"count:I"}));

        assertEquals(
                "MIXIN_TARGET_MEMBER_MALFORMED",
                unresolved(registry.resolve("net/minecraft/Holder", "count:Q")).refusal().code(),
                "Q 不是合法的 JVM 类型字符");
    }

    @Test
    void fieldSelectorForAMemberThatIsNotThereIsNotMalformed(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, classWith(
                directory, "net/minecraft/Holder", new String[0], new String[] {"count:I"}));

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved =
                unresolved(registry.resolve("net/minecraft/Holder", "absent:I"));

        assertTrue(
                !"MIXIN_TARGET_MEMBER_MALFORMED".equals(unresolved.refusal().code()),
                "形态成立而成员不在，是「解析不到」而不是「写坏了」，两者归因不同");
    }

    // ── 夹具：与同目录既有用例同一种造法（写 classes 目录，不碰真实索引） ─────────────────────

    private static JarInjectionTargetRegistry registry(Path directory, Path classes) throws IOException {
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
    }

    private static Path classWith(Path directory, String internalName, String[] methods, String[] fields)
            throws IOException {
        Path classes = directory.resolve("classes");
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        for (String field : fields) {
            int colon = field.indexOf(':');
            FieldVisitor visitor = writer.visitField(
                    Opcodes.ACC_PUBLIC, field.substring(0, colon), field.substring(colon + 1), null, null);
            visitor.visitEnd();
        }
        for (String method : methods) {
            int paren = method.indexOf('(');
            String name = method.substring(0, paren);
            String descriptor = method.substring(paren);
            writer.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null).visitEnd();
        }
        writer.visitEnd();
        Path target = classes.resolve(internalName + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
        return classes;
    }

    private static JarInjectionTargetRegistry.Resolution.Resolved resolved(
            JarInjectionTargetRegistry.Resolution resolution) {
        assertTrue(
                resolution instanceof JarInjectionTargetRegistry.Resolution.Resolved,
                "期望解析成功，实际是 " + resolution);
        return (JarInjectionTargetRegistry.Resolution.Resolved) resolution;
    }

    private static JarInjectionTargetRegistry.Resolution.Unresolved unresolved(
            JarInjectionTargetRegistry.Resolution resolution) {
        assertTrue(
                resolution instanceof JarInjectionTargetRegistry.Resolution.Unresolved,
                "期望被拒，实际是 " + resolution);
        return (JarInjectionTargetRegistry.Resolution.Unresolved) resolution;
    }
}
