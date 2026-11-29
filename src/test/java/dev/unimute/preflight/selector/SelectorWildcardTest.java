package dev.unimute.preflight.selector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.host.HostClassIndex;
import java.io.IOException;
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
 * 前缀通配选择器（{@code name*}）的分类。
 *
 * <p>真实制品里 {@code method_18099*}、{@code <init>*} 都是这个形态。它和「畸形」「宿主里没有这个成员」
 * 是三件不同的事，混成一种归因会让模组侧收到错误的修复动作——所以这里单独钉住它的形态分类与退出码。
 */
class SelectorWildcardTest {

    private static final String TARGET = "a.b.Target";

    @Test
    void wildcardPrefixIsALegalFormWeDoNotInterpret(@TempDir Path directory) throws IOException {
        HostClassIndex index = hostIndex(directory);

        SelectorResolver.Parsed.Wildcard wildcard = assertInstanceOf(
                SelectorResolver.Parsed.Wildcard.class,
                SelectorResolver.parse("method_18099*"),
                "通配是合法形态，不是畸形");
        assertEquals("method_18099", wildcard.prefix());

        SelectorResolver.Resolution.WildcardUnsupported resolution = assertInstanceOf(
                SelectorResolver.Resolution.WildcardUnsupported.class,
                SelectorResolver.resolve(index, TARGET, "method_18099*"));
        assertEquals(SelectorResolver.Code.SELECTOR_WILDCARD_UNSUPPORTED, resolution.code());
        assertTrue(resolution.detail().contains("不是「宿主里没有这个成员」"), resolution.detail());
    }

    @Test
    void wildcardStaysDistinctFromRegexAndFromMissingMembers(@TempDir Path directory) throws IOException {
        HostClassIndex index = hostIndex(directory);

        assertEquals(
                SelectorResolver.Code.SELECTOR_UNRESOLVED,
                ((SelectorResolver.Resolution.Unresolved) SelectorResolver.resolve(index, TARGET, "/<init>/")).code(),
                "正则选择器仍走它自己的码，不能和通配混成一种");
        assertEquals(
                SelectorResolver.Code.SELECTOR_UNRESOLVED,
                ((SelectorResolver.Resolution.Unresolved) SelectorResolver.resolve(index, TARGET, "jump")).code(),
                "宿主里没有的名字仍是「查不到」");
    }

    private static HostClassIndex hostIndex(Path directory) throws IOException {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "a/b/Target", null, "java/lang/Object", null);
        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 1);
        method.visitEnd();
        writer.visitEnd();

        Path jar = directory.resolve("host.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new ZipEntry("a/b/Target.class"));
            zip.write(writer.toByteArray());
            zip.closeEntry();
        }
        return HostClassIndex.ofJars(java.util.List.of(jar));
    }
}
