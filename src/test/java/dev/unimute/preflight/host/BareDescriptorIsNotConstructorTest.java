package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 只有描述符、没有名字的选择器（{@code "(I)V"}）是「缺少方法名」，**不是构造器**。
 *
 * <p>上游的构造器目标是明写 {@code <init>} 的（refmap 也写 {@code <init>}）。把 {@code "(I)V"} 当成构造器，
 * 等于我们替模组推断了一个它没写的名字，并且还会给出一个指向错误方向的码（{@code SCOPE_UNSUPPORTED}
 * 「…是构造函数」）——修的方向在模组侧「改写选择器」，而真因在我们这里「没读出名字」。
 */
class BareDescriptorIsNotConstructorTest {

    private static final String HOST = "net.minecraft.client.MinecraftClient";

    @Test
    void descriptorWithoutNameIsRefusedAsMissingNameNotAsConstructor(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        JarInjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Unresolved.class, registry.resolve(HOST, "(I)V"));

        assertEquals("MIXIN_TARGET_MEMBER_MALFORMED", unresolved.refusal().code());
        assertTrue(unresolved.refusal().detail().contains("缺少方法名"), unresolved.refusal().detail());
        assertTrue(
                !unresolved.refusal().detail().contains("构造函数"),
                "只有描述符不许被说成构造器: " + unresolved.refusal().detail());
    }

    @Test
    void explicitConstructorSelectorIsResolvedAsAnInitializerTarget(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory);

        // 旧断言记的是「构造器一律 SCOPE_UNSUPPORTED」，该口径已被 L3 的构造器承载实现取代：
        // 上游把 <init> 当普通方法解析（语料里 53 条 initializer 目标在原版 Fabric 上都能跑），
        // 所以构造器现在按目标类真实成员表解析，类里声明了就命中。
        JarInjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Resolved.class, registry.resolve(HOST, "<init>()V"));

        assertEquals("<init>()V", resolved.member(), "构造器目标带出去的是 <init> 与其描述符");
    }

    private static JarInjectionTargetRegistry registry(Path directory) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(HOST.replace('.', '/') + ".class", hostClassBytes());
        return JarInjectionTargetRegistry.fromHostJar(writeJar(directory, "host.jar", entries));
    }

    private static byte[] hostClassBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V21,
                Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER,
                HOST.replace('.', '/'),
                null,
                "java/lang/Object",
                null);
        MethodVisitor constructor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.visitCode();
        constructor.visitInsn(Opcodes.RETURN);
        constructor.visitMaxs(0, 1);
        constructor.visitEnd();
        MethodVisitor tick = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        tick.visitCode();
        tick.visitInsn(Opcodes.RETURN);
        tick.visitMaxs(0, 1);
        tick.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static Path writeJar(Path directory, String name, Map<String, byte[]> entries) throws IOException {
        Files.createDirectories(directory);
        Path jar = directory.resolve(name);
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new JarEntry(entry.getKey()));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return jar;
    }
}
