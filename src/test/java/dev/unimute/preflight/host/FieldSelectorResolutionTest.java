package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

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
 * 显式字段选择器（{@code name:desc}）必须<b>真的查字段</b>，不能直接下否定结论。
 *
 * <p>此前这一支没有读过 {@code facts.fields()}：索引里真实存在的字段被判成「模组声明不存在」。
 * 这是最贵的一类错——玩家看到的是自己的模组坏了，而模组是对的，日志里还给不出一条能反驳的证据。
 * 四条用例覆盖三种结局：命中（本类声明）、命中（声明在父类上）、同名不同描述符、真不存在。
 */
class FieldSelectorResolutionTest {

    private static final String ENTITY = "net.minecraft.Entity";

    @Test
    void declaredFieldResolvesWithItsRealKey(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory)
                .defining(ENTITY, "java/lang/Object", new String[] {"tick:()V"}, new String[] {"health:I"})
                .build();

        JarInjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Resolved.class, registry.resolve(ENTITY, "health:I"));

        assertEquals("health:I", resolved.member(), "字段选择器命中时带去的是 name:desc，不是 name");
        assertEquals(ENTITY, resolved.declaredBy());
    }

    @Test
    void fieldDeclaredOnSuperTypeIsResolvedThroughTheChain(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory)
                .defining("net/minecraft/LivingEntity", "java/lang/Object", new String[] {"tick:()V"}, new String[] {"health:I"})
                .defining(ENTITY, "net/minecraft/LivingEntity", new String[] {"tick:()V"}, new String[0])
                .build();

        JarInjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Resolved.class, registry.resolve(ENTITY, "health:I"));

        assertEquals("net.minecraft.LivingEntity", resolved.declaredBy(), "字段声明在父类上时，真实声明者要带出去");
    }

    @Test
    void sameNameWithAnotherDescriptorIsASignatureMismatchNotAnAbsence(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory)
                .defining(ENTITY, "java/lang/Object", new String[] {"tick:()V"}, new String[] {"health:I"})
                .build();

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "health:J"));

        assertEquals("MIXIN_TARGET_SIGNATURE_MISMATCH", unresolved.refusal().code(), "同名字段不同描述符是签名不一致");
    }

    @Test
    void genuinelyAbsentFieldStillReportsAnAbsence(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory)
                .defining(ENTITY, "java/lang/Object", new String[] {"tick:()V"}, new String[] {"health:I"})
                .build();

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(ENTITY, "mana:I"));

        assertEquals("MIXIN_TARGET_MEMBER_UNRESOLVED", unresolved.refusal().code(), "字段路径也要能给出有证据的否定");
    }

    private static Fixture registry(Path directory) {
        return new Fixture(directory.resolve("classes"));
    }

    /** 逐类写进同一棵目录，最后一次建索引：一份索引答全部类，正是产品的形态。 */
    private static final class Fixture {

        private final Path classes;

        Fixture(Path classes) {
            this.classes = classes;
        }

        Fixture defining(String name, String superName, String[] methods, String[] fields) throws IOException {
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName, null);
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
            Path file = classes.resolve(name + ".class");
            Files.createDirectories(file.getParent());
            Files.write(file, writer.toByteArray());
            return this;
        }

        JarInjectionTargetRegistry build() throws IOException {
            return new JarInjectionTargetRegistry(HostClassIndex.ofClassesDirectory(classes));
        }
    }
}
