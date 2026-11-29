package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 宿主索引的三类新事实：字段、接口、来源，以及多份宿主源合并时的冲突判据。
 *
 * <p>字段与接口都不是可选项：渲染组里有 {@code field_3649}、{@code field_40539} 这类字段级目标，
 * 而 {@code Level#method_8314} 这类成员声明在接口上，只走父类链会被误判成「成员确实不存在」。
 */
class HostStructureIndexTest {

    @Test
    void fieldsAndInterfacesAreRecorded(@TempDir Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "sample/Node", "java/lang/Object", new String[] {"sample/Tickable"}, new String[] {"tick:()V"}, new String[] {"count:I"});
        writeClass(classes, "sample/Tickable", "java/lang/Object", new String[0], new String[] {"tick:()V"}, new String[0]);

        HostClassIndex index = HostClassIndex.ofClassesDirectory(classes);

        assertEquals(Set.of("tick()V"), index.declaredMethods("sample.Node").orElseThrow());
        assertEquals(Set.of("count:I"), index.declaredFields("sample.Node").orElseThrow());
        assertEquals(Set.of("sample.Tickable"), index.declaredInterfaces("sample.Node").orElseThrow());
        assertTrue(
                index.superTypes("sample.Node").orElseThrow().contains("sample.Tickable"),
                "父类型必须同时包含接口，否则接口上的成员永远解析不到");
        assertEquals("classes", index.originOf("sample.Node").orElseThrow());
    }

    @Test
    void conflictingHostSourcesAreRejectedInsteadOfSilentlyPreferred(@TempDir Path directory) throws IOException {
        Path first = directory.resolve("first.jar");
        writeJar(first, "sample/Node", "java/lang/Object", new String[] {"tick:()V"});
        Path second = directory.resolve("second.jar");
        writeJar(second, "sample/Node", "java/lang/Object", new String[] {"tock:()V"});

        HostClassIndex.ConflictingClassException failure = assertThrows(
                HostClassIndex.ConflictingClassException.class, () -> HostClassIndex.ofJars(List.of(first, second)));
        assertTrue(failure.getMessage().contains("sample.Node"), failure.getMessage());
    }

    @Test
    void identicalClassesFromTwoSourcesMerge(@TempDir Path directory) throws IOException {
        Path first = directory.resolve("first.jar");
        writeJar(first, "sample/Node", "java/lang/Object", new String[] {"tick:()V"});
        Path second = directory.resolve("second.jar");
        writeJar(second, "sample/Node", "java/lang/Object", new String[] {"tick:()V"});

        HostClassIndex index = HostClassIndex.ofJars(List.of(first, second));

        assertEquals(1, index.classCount());
        assertEquals("first.jar", index.originOf("sample.Node").orElseThrow(), "来源取第一个命中的宿主源");
    }

    private static void writeJar(Path jar, String name, String superName, String[] methods) throws IOException {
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
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry(name + ".class"));
            zip.write(writer.toByteArray());
            zip.closeEntry();
        }
    }

    private static void writeClass(
            Path root, String name, String superName, String[] interfaces, String[] methods, String[] fields)
            throws IOException {
        ClassWriter writer = new ClassWriter(0);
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
