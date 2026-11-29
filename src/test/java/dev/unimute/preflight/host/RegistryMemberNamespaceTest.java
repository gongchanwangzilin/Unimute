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
 * 同名成员在方法命名空间与字段命名空间里各算各的。
 *
 * <p>1.20.1 的 {@code ArmorTrim} 同时有 {@code innerTexture} 字段与方法，create 的 mixin 只写了名字。
 * 按 ANY 判是「歧义」，按 METHOD 判是唯一命中——而 {@code @Inject(method=...)} 本来就只能落在方法上。
 * 命名空间不是我们加的宽松条件，是选择器自己已经说了的信息。
 */
class RegistryMemberNamespaceTest {

    private static final String OWNER = "net.minecraft.Holder";

    @Test
    void sameNameFieldAndMethodIsAmbiguousWithoutANamespace(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        assertTrue(
                registry.resolve(OWNER, "value") instanceof JarInjectionTargetRegistry.Resolution.Unresolved,
                "两格都算进来时，缺描述符确实定不了落点");
    }

    @Test
    void methodNamespaceResolvesTheMethodAndIgnoresTheField(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        JarInjectionTargetRegistry.Resolution.Resolved resolved = (JarInjectionTargetRegistry.Resolution.Resolved)
                registry.resolveIn(OWNER, "value", JarInjectionTargetRegistry.Namespace.METHOD);

        assertEquals("value()I", resolved.member());
    }

    @Test
    void fieldNamespaceResolvesTheFieldOnly(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        JarInjectionTargetRegistry.Resolution.Resolved resolved = (JarInjectionTargetRegistry.Resolution.Resolved)
                registry.resolveIn(OWNER, "value", JarInjectionTargetRegistry.Namespace.FIELD);

        assertEquals("value:I", resolved.member());
    }

    private static JarInjectionTargetRegistry registry(Path directory) throws IOException {
        Path root = directory.resolve("classes");
        Files.createDirectories(root.resolve("net/minecraft"));
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, "net/minecraft/Holder", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "value", "()I", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.ICONST_0);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 1);
        method.visitEnd();
        FieldVisitor field = writer.visitField(Opcodes.ACC_PUBLIC, "value", "I", null, null);
        field.visitEnd();
        writer.visitEnd();
        Files.write(root.resolve("net/minecraft/Holder.class"), writer.toByteArray());
        return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(root));
    }
}
