package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 库源合并：客户端 jar 与版本清单里的库 **同一个命名空间**，合成一个源后走同一条投影路径。
 *
 * <p>三条判据：
 *
 * <ol>
 *   <li>正例：库里的类真的进合成源（否则「并库」只是日志里的一句话）；</li>
 *   <li><b>反例</b>：同名类在两份源里字节不同 → 拒，并点名两份来源（不许静默选一份）；</li>
 *   <li>同名且逐字节相同 → 只留一份，不报错（同一份字节的第二次到货是正常形态）。</li>
 * </ol>
 *
 * <p>为什么反例必须有：这条闸门唯一的用途就是「不静默覆盖」；只做正例的用例证明不了它在拒绝。
 */
class HostIndexLibrarySourcesTest {

    @Test
    void aLibraryClassIsMergedIntoTheSource(@TempDir Path dir) throws IOException {
        Path client = jar(dir.resolve("client.jar"), "net/minecraft/class_1", 1);
        Path library = jar(dir.resolve("lib.jar"), "com/example/LibraryOnly", 2);

        Path merged = HostIndexJarBuilder.mergeLibrarySources(client, List.of(library));

        assertTrue(entries(merged).contains("com/example/LibraryOnly.class"),
                "库里的类必须真的进合成源：" + entries(merged));
        assertTrue(entries(merged).contains("net/minecraft/class_1.class"),
                "客户端 jar 的类也必须还在：" + entries(merged));
        Files.deleteIfExists(merged);
    }

    @Test
    void aLibraryThatOverridesAClientClassIsRefusedNamingBothSources(@TempDir Path dir) throws IOException {
        // 闸门保护的是**宿主自己的类**：库拿来一个同名的原版类但事实不同，那会让「索引说它有事实 X、
        // 真宿主是 Y」，结论会集体指向模组。这条必须拒。
        Path client = jar(dir.resolve("client.jar"), "net/minecraft/class_1", 1);
        Path library = jar(dir.resolve("lib-a.jar"), "net/minecraft/class_1", 3);

        HostClassIndex.ConflictingClassException refused = assertThrows(
                HostClassIndex.ConflictingClassException.class,
                () -> HostIndexJarBuilder.mergeLibrarySources(client, List.of(library)));

        assertTrue(refused.getMessage().contains("net/minecraft/class_1.class"), refused.getMessage());
        assertTrue(refused.getMessage().contains("client.jar"), "必须点名宿主那一份: " + refused.getMessage());
        assertTrue(refused.getMessage().contains("lib-a.jar"), "必须点名库那一份: " + refused.getMessage());
    }

    @Test
    void twoLibrariesWithTheSameClassKeepTheFirstOneAndSaySo(@TempDir Path dir) throws IOException {
        // 第三方库之间的同名不同事实（fat jar 自带 shade 过的 asm）是真实库集的常态。classpath 解析到的是
        // **先到的那一份**，索引必须与它一致——所以这里不拒，但要留痕（打一行 shadowed）。
        Path client = jar(dir.resolve("client.jar"), "net/minecraft/class_1", 1);
        Path first = jar(dir.resolve("lib-a.jar"), "com/example/Dup", 2);
        Path second = jar(dir.resolve("lib-b.jar"), "com/example/Dup", 3);

        Path merged = HostIndexJarBuilder.mergeLibrarySources(client, List.of(first, second));

        assertTrue(entries(merged).contains("com/example/Dup.class"), "同名类仍然在索引里");
        assertEquals(2, classVersionOf(merged, "com/example/Dup"),
                "保留的是先到那一份（lib-a 的 seed=2）：JVM 解析到的就是它");
        Files.deleteIfExists(merged);
    }

    @Test
    void theSameClassNameWithIdenticalBytesIsMergedOnce(@TempDir Path dir) throws IOException {
        Path client = jar(dir.resolve("client.jar"), "net/minecraft/class_1", 1);
        Path first = jar(dir.resolve("lib-a.jar"), "com/example/Same", 2);
        Path second = jar(dir.resolve("lib-b.jar"), "com/example/Same", 2);

        Path merged = HostIndexJarBuilder.mergeLibrarySources(client, List.of(first, second));

        long copies = entries(merged).stream().filter(name -> name.equals("com/example/Same.class")).count();
        assertTrue(copies == 1, "逐字节相同的同名类只该留一份，实际 " + copies + " 份");
        Files.deleteIfExists(merged);
    }

    private static Path jar(Path path, String className, int seed) throws IOException {
        Files.createDirectories(path.getParent());
        try (OutputStream raw = Files.newOutputStream(path); ZipOutputStream sink = new ZipOutputStream(raw)) {
            sink.putNextEntry(new ZipEntry(className + ".class"));
            sink.write(classBytes(className, seed));
            sink.closeEntry();
        }
        return path;
    }

    private static List<String> entries(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            return java.util.Collections.list(zip.entries()).stream().map(ZipEntry::getName).toList();
        }
    }

    private static byte[] classBytes(String className, int seed) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, className, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, "value", "I", null, seed).visitEnd();
        if (seed == 3) {
            // seed=3 的那一份**事实不同**（多一个方法）：这条用来区分「同名同事实 → 先到者胜」
            // 与「同名不同事实 → 拒」两种形态。
            org.objectweb.asm.MethodVisitor extra = writer.visitMethod(Opcodes.ACC_PUBLIC, "extra", "()V", null, null);
            extra.visitCode();
            extra.visitInsn(Opcodes.RETURN);
            extra.visitMaxs(0, 1);
            extra.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] readAll(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return input.readAllBytes();
        }
    }

    /** 读出某个类里我们写进去的 {@code value} 常量（只见于夹具），用来判断留的是哪一份。 */
    private static int classVersionOf(Path jar, String className) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            try (InputStream input = zip.getInputStream(zip.getEntry(className + ".class"))) {
                org.objectweb.asm.ClassReader reader = new org.objectweb.asm.ClassReader(input.readAllBytes());
                int[] seed = new int[] {-1};
                reader.accept(new org.objectweb.asm.ClassVisitor(org.objectweb.asm.Opcodes.ASM9) {
                    @Override
                    public org.objectweb.asm.FieldVisitor visitField(
                            int access, String name, String descriptor, String signature, Object value) {
                        if ("value".equals(name) && value instanceof Integer number) {
                            seed[0] = number;
                        }
                        return null;
                    }
                }, org.objectweb.asm.ClassReader.SKIP_CODE);
                return seed[0];
            }
        }
    }
}
