package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「加宽视图必须是源 jar 的超集」这条判据的两向用例。
 *
 * <p>它存在的理由是一个真实的误判链：视图里少了一个成员 → javac 报 {@code cannot find symbol} →
 * 读日志的人认为「我们缺这个垫片」→ 去改垫片，而真正丢成员的地方永远没人查。所以判据必须两向：
 * <b>少了成员要拒</b>（反例），<b>只加成员、只放宽 access 要放行</b>（正例）。
 *
 * <p>夹具是两对合成 jar：源 jar 里一个类两个方法；视图 jar 分别「少一个方法」「一模一样」「多一个方法」。
 * 走的是产品那条 {@link CompileView#requireSuperset}，不另写一份比较逻辑。
 */
class CompileViewSupersetTest {

    private static final String TARGET = "net/minecraft/class_1799";
    private static final String FIRST = "method_7953";
    private static final String SECOND = "method_7954";
    private static final String DESCRIPTOR = "(Lnet/minecraft/class_2487;)Lnet/minecraft/class_2487;";

    @Test
    void aViewThatDropsAMemberIsRefused(@TempDir Path directory) throws IOException {
        Path source = jar(directory.resolve("source.jar"), classWith(FIRST, SECOND, Opcodes.ACC_PUBLIC));
        Path narrowed = jar(directory.resolve("narrowed.jar"), classWith(FIRST, null, Opcodes.ACC_PUBLIC));

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> CompileView.requireSuperset(source, narrowed));

        assertTrue(refused.getMessage().contains("COMPILE_VIEW_NARROWED"),
                "少了成员必须是这一枚码，不许由后面的编译错误替我们说: " + refused.getMessage());
        assertTrue(refused.getMessage().contains(SECOND + DESCRIPTOR),
                "要点名少的是哪个成员（名字+描述符），否则读的人不知道丢了什么；"
                        + "这一份视图丢的是 " + SECOND + "，报成 " + FIRST + " 等于指错人: "
                        + refused.getMessage());
    }

    @Test
    void aViewThatOnlyWidensAccessOrAddsMembersIsAccepted(@TempDir Path directory) throws IOException {
        Path source = jar(directory.resolve("source.jar"), classWith(FIRST, SECOND, Opcodes.ACC_PRIVATE));
        Path widened = jar(directory.resolve("widened.jar"),
                classWith(FIRST, SECOND, Opcodes.ACC_PUBLIC, "method_9000"));

        CompileView.SupersetReport report = assertDoesNotThrow(
                () -> CompileView.requireSuperset(source, widened));

        assertEquals(1, report.classes(), "比过几个类要如实报，0 与「没比」必须能分开");
        assertEquals(3, report.members(),
                "源 jar 的成员数按「名字+描述符」数：<init> 与两个方法各算一个；"
                        + "视图多出来的那条不计入这个数");
    }

    @Test
    void aViewThatDropsAWholeClassIsRefused(@TempDir Path directory) throws IOException {
        Path source = jar(directory.resolve("source.jar"), classWith(FIRST, SECOND, Opcodes.ACC_PUBLIC));
        Path empty = jar(directory.resolve("empty.jar"), new LinkedHashMap<>());

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> CompileView.requireSuperset(source, empty));

        assertTrue(refused.getMessage().contains("缺类条目 " + TARGET + ".class"),
                "整类都不在时要说「缺类条目」，不许报成「少成员 0 个」: " + refused.getMessage());
    }

    // ---------------------------------------------------------------- 夹具

    /** 一个只含 {@code <init>} 与点名方法的类字节。{@code second == null} 表示只写一个方法。 */
    private static Map<String, byte[]> classWith(String first, String second, int memberAccess) {
        return classWith(first, second, memberAccess, null);
    }

    private static Map<String, byte[]> classWith(String first, String second, int memberAccess, String extra) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, TARGET, null, "java/lang/Object", null);
        constructor(writer);
        method(writer, first, memberAccess);
        if (second != null) {
            method(writer, second, memberAccess);
        }
        if (extra != null) {
            method(writer, extra, Opcodes.ACC_PUBLIC);
        }
        writer.visitEnd();
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(TARGET + ".class", writer.toByteArray());
        return entries;
    }

    private static void constructor(ClassWriter writer) {
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
    }

    /** 体只 {@code return null}：这条判据只看成员表，不看语义。 */
    private static void method(ClassWriter writer, String name, int access) {
        MethodVisitor method = writer.visitMethod(access, name, DESCRIPTOR, null, null);
        method.visitCode();
        method.visitInsn(Opcodes.ACONST_NULL);
        method.visitInsn(Opcodes.ARETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
    }

    private static Path jar(Path file, Map<String, byte[]> entries) throws IOException {
        try (OutputStream out = Files.newOutputStream(file); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                ZipEntry copy = new ZipEntry(entry.getKey());
                copy.setTime(0L);
                zip.putNextEntry(copy);
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return file;
    }
}
