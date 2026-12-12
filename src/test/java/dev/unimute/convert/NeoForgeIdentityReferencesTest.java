package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 身份查询符号的扫描器：按引用计，能证伪。
 *
 * <p><b>为什么要一条正例</b>：语料里 45 件加候选件全是 0 命中（1.20.1 没有 {@code net.neoforged} 引用），
 * 只跑真实语料的话这条判据「命中 0」既可能是「确实没有」，也可能是「扫描根本没生效」——两者在报表里
 * 长得一模一样。所以这里用 ASM 现造一个**确实引用 {@code net.neoforged}** 的类，证明扫描能看见它；
 * 再造一个不引用的类，证明它不误报。
 */
class NeoForgeIdentityReferencesTest {

    @Test
    void scanningFindsNeoForgedReferencesInPlantedBytecode(@TempDir Path directory) throws IOException {
        Path jar = syntheticJar(directory, "planted.jar", callingClass("planted/Probe"));

        NeoForgeIdentityReferences.Scan scan = NeoForgeIdentityReferences.scan(SourceJar.open(jar));

        assertEquals(1, scan.classCount(), "植入的类必须被看见：" + scan.symbols());
        assertTrue(
                scan.symbols().contains("net/neoforged/fml/Platform#isNeoForge"),
                "方法引用要按 owner#name 记下来，实际：" + scan.symbols());
        assertTrue(
                scan.symbols().stream().anyMatch(s -> s.startsWith("net/neoforged/")),
                "类型引用也要记下来，实际：" + scan.symbols());
    }

    @Test
    void modInternalIsNeoForgeHelperIsNotCountedAsAskingUs(@TempDir Path directory) throws IOException {
        // 真实反例：PuzzlesLib 的 `fuzs/puzzleslib/api/core/v1/ModLoader#isNeoForge()` 是自己实现的
        // 「我这次初始化在哪个加载器下」，实现体是 `NEOFORGE == this`，问的是它自己。
        Path jar = syntheticJar(directory, "own-helper.jar", callingClassWithOwner("fuzs/puzzleslib/api/core/v1/ModLoader"));

        NeoForgeIdentityReferences.Scan scan = NeoForgeIdentityReferences.scan(SourceJar.open(jar));

        assertEquals(0, scan.classCount(), "模组自己的 isNeoForge 助手不算「问我们」：" + scan.symbols());
    }

    @Test
    void scanningReportsNothingForAClassThatDoesNotAsk(@TempDir Path directory) throws IOException {
        Path jar = syntheticJar(directory, "clean.jar", plainClass());

        NeoForgeIdentityReferences.Scan scan = NeoForgeIdentityReferences.scan(SourceJar.open(jar));

        assertEquals(0, scan.classCount(), "不引用就不许报：" + scan.symbols());
        assertEquals(0, scan.symbols().size());
    }

    @Test
    void unreadableClassIsNamedInsteadOfTreatedAsClean(@TempDir Path directory) throws IOException {
        Path jar = syntheticJar(directory, "broken.jar", new byte[] {(byte) 0xCA, (byte) 0xFE, 0x01});

        IllegalStateException refused = assertThrows(
                IllegalStateException.class,
                () -> NeoForgeIdentityReferences.scan(SourceJar.open(jar)),
                "读不动必须抛，不许当成「没有引用」");
        assertTrue(refused.getMessage().contains("planted/Probe.class"), "要点名条目：" + refused.getMessage());
    }

    private static Path syntheticJar(Path directory, String name, byte[] classBytes) throws IOException {
        Path jar = directory.resolve(name);
        try (OutputStream out = Files.newOutputStream(jar);
                JarOutputStream jarOut = new JarOutputStream(out)) {
            jarOut.putNextEntry(new JarEntry("planted/Probe.class"));
            jarOut.write(classBytes);
            jarOut.closeEntry();
        }
        return jar;
    }

    /** 一个调用 {@code owner#isNeoForge()} 的类；owner 换成模组自己的类就变成「问自己」的形态。 */
    private static byte[] callingClassWithOwner(String owner) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "planted/Probe", null, "java/lang/Object", null);
        MethodVisitor method =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "probe", "()Z", null, null);
        method.visitCode();
        method.visitMethodInsn(Opcodes.INVOKESTATIC, owner, "isNeoForge", "()Z", false);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个调用 {@code net/neoforged/fml/Platform.isNeoForge()} 的类。 */
    private static byte[] callingClass(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        MethodVisitor method =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "probe", "()Z", null, null);
        method.visitCode();
        method.visitMethodInsn(
                Opcodes.INVOKESTATIC, "net/neoforged/fml/Platform", "isNeoForge", "()Z", false);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** 一个什么都不问的类。 */
    private static byte[] plainClass() {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "planted/Probe", null, "java/lang/Object", null);
        MethodVisitor method =
                writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "probe", "()Z", null, null);
        method.visitCode();
        method.visitInsn(Opcodes.ICONST_0);
        method.visitInsn(Opcodes.IRETURN);
        method.visitMaxs(1, 0);
        method.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
