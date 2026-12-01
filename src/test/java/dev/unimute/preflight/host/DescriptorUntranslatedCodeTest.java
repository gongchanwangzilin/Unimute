package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「描述符对不上」必须分两档：我们换不过去（我方债）与换过去确实没有（模组写错了）。
 *
 * <p>为什么这两条用例必须成对：只做一档就是单向偏置。只有「换过去没有」那一档，我们视野不全时
 * 会把责任推给模组；只有「换不过去」那一档，一个真正写错签名的模组会被记成我们的缺口而永远不派活。
 * 两条用例的唯一变量是描述符里的类型在不在索引里。
 */
class DescriptorUntranslatedCodeTest {

    private static final String HOST = "net.minecraft.Entity";

    @Test
    void literalHitWinsEvenWhenTheDescriptorTypeHasNoProjection(@TempDir Path directory) throws IOException {
        // 判据先按字面比：宿主类逐字符声明了 tick(Lnet/minecraft/class_1234;)V，解析就该成功。
        // 先查「描述符里的类型可不可换」再比字面，会把真实存在的声明判成我方债——那是误杀，
        // 而且是最坏的一种：我们对着正确的模组说「这行我们没做到」。
        JarInjectionTargetRegistry registry = registry(directory)
                .defining(HOST, "java/lang/Object", new String[] {"tick:(Lnet/minecraft/class_1234;)V"}, new String[0])
                .build();

        assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve(HOST, "tick(Lnet/minecraft/class_1234;)V"),
                "字面命中优先：描述符里的类型换不过去，不影响「宿主就声明了这一条」这个事实");
    }

    @Test
    void unprojectableDescriptorAgainstADifferentDeclarationIsOurDebt(@TempDir Path directory) throws IOException {
        // 这一对才是那条码的真正形态：宿主声明的是另一个签名，而制品要的那个类型我们换不过去——
        // 于是「宿主没有这一条」这句话我们证不出来（可能只是名字不对），举证责任在我们这边。
        JarInjectionTargetRegistry registry = registry(directory)
                .defining(HOST, "java/lang/Object", new String[] {"tick:(Ljava/lang/String;)V"}, new String[0])
                .build();

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(HOST, "tick(Lnet/minecraft/class_1234;)V"));

        assertEquals(
                "MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED",
                unresolved.refusal().code(),
                "描述符里的类型换不过去、而宿主声明的是另一个签名：这一档记我方债，不许算成模组写错");
        assertTrue(
                unresolved.refusal().detail().contains("class_1234"),
                "detail 要点名换不过去的那个类型: " + unresolved.refusal().detail());
    }

    @Test
    void translatableDescriptorThatHostDoesNotDeclareStaysAModDefect(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory)
                .defining(HOST, "java/lang/Object", new String[] {"tick:(Ljava/lang/String;)V"}, new String[0])
                .build();

        // 描述符里只有平台类：换算必然成功，宿主确实没有 (J)V 这个签名 → 模组写错了。
        JarInjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(HOST, "tick(J)V"));

        assertEquals(
                "MIXIN_TARGET_SIGNATURE_MISMATCH",
                unresolved.refusal().code(),
                "换算成功之后仍对不上，才是模组写的签名不存在");
        assertFalse(
                unresolved.refusal().detail().contains("换算没完成"),
                "这一档不许带「我们没看清」的措辞: " + unresolved.refusal().detail());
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
