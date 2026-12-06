package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 索引自证里的命中行必须印出来：记了没人读，和没记一样。
 *
 * <p>这是一类具体的缺陷形态，不是洁癖：`hitLines()` 记的是「这个名字命中了几条」，
 * 而 `index-selfreport` 此前只印 `choices`（多条时我们选了哪条）。只印后者时，多匹配在日志里等于没发生过，
 * 于是「按名字+描述符精确匹配」这件事有没有真的生效，只能靠读代码猜。
 *
 * <p>判据是数量对齐：印出来的 `index-hit` 行数 = `hitLines()` 的条数 = 头一行里的 `hits=`。
 */
class IndexHitReportTest {

    @Test
    void everyRecordedHitLineIsPrintedAndCounted(@TempDir Path directory) throws Exception {
        Path jar = jar(directory.resolve("host.jar"));
        JarInjectionTargetRegistry index = JarInjectionTargetRegistry.fromHostJar(jar);

        // 一次成员解析就会记一条命中行；不解析时 hitLines() 是空的，那正是「没发生过」。
        index.resolve("a.A", "own()V");
        assertFalse(index.hitLines().isEmpty(), "解析过一次成员之后必须留下命中行，否则本用例没验到打印");

        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        LoaderMain.printIndexSelfReport(index, new PrintStream(buffer, true, StandardCharsets.UTF_8));
        String text = buffer.toString(StandardCharsets.UTF_8);

        long printed = text.lines().filter(line -> line.startsWith("index-hit ")).count();
        assertEquals(index.hitLines().size(), printed, "记了几条就要印几行:\n" + text);
        assertTrue(text.contains("hits=" + index.hitLines().size()),
                "头一行要带同一个数，别让人去数行:\n" + text);
    }

    private static Path jar(Path target) throws Exception {
        Files.createDirectories(target.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
            zip.putNextEntry(new ZipEntry("a/A.class"));
            zip.write(classBytes());
            zip.closeEntry();
        }
        return target;
    }

    private static byte[] classBytes() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "a/A", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "own", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
