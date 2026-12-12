package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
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
    void theSameClassNameWithDifferentBytesIsRefusedNamingBothSources(@TempDir Path dir) throws IOException {
        Path client = jar(dir.resolve("client.jar"), "net/minecraft/class_1", 1);
        Path first = jar(dir.resolve("lib-a.jar"), "com/example/Dup", 2);
        Path second = jar(dir.resolve("lib-b.jar"), "com/example/Dup", 3);

        HostClassIndex.ConflictingClassException refused = assertThrows(
                HostClassIndex.ConflictingClassException.class,
                () -> HostIndexJarBuilder.mergeLibrarySources(client, List.of(first, second)));

        assertTrue(refused.getMessage().contains("com/example/Dup.class"), refused.getMessage());
        assertTrue(refused.getMessage().contains("lib-a.jar"), "必须点名第一份来源: " + refused.getMessage());
        assertTrue(refused.getMessage().contains("lib-b.jar"), "必须点名第二份来源: " + refused.getMessage());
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
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] readAll(Path path) throws IOException {
        try (InputStream input = Files.newInputStream(path)) {
            return input.readAllBytes();
        }
    }
}
