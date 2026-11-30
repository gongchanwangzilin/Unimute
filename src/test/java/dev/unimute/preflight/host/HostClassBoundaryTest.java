package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 链节点的三档判定，两个方向各一条。
 *
 * <p>反方向（平台类算边界）单独一条、正方向（真缺失仍算缺口）也单独一条：只判一个方向的判据，
 * 通常是那个从没触发过的方向——而这一条的代价是把 {@code java/lang/Object} 写成模组的债。
 */
final class HostClassBoundaryTest {

    @Test
    void platformSuperTypeIsABoundaryNotAGap(@TempDir Path directory) throws IOException {
        Path jar = jarWith(directory, Map.of("com/example/Child", "java/lang/Object"));
        HostClassIndex index = HostClassIndex.ofJar(jar);

        assertEquals(HostClassBoundary.Kind.RESOLVED, HostClassBoundary.of(index, "com.example.Child"));
        assertEquals(
                HostClassBoundary.Kind.PLATFORM_BOUNDARY,
                HostClassBoundary.of(index, "java/lang/Object"),
                "JDK 平台类是继承终点，不是「字节码不在本次输入里」");
    }

    @Test
    void missingMiddleClassStaysAGap(@TempDir Path directory) throws IOException {
        Path jar = jarWith(directory, Map.of("com/example/Child", "com/example/Absent"));
        HostClassIndex index = HostClassIndex.ofJar(jar);

        assertEquals(
                HostClassBoundary.Kind.UNRESOLVED,
                HostClassBoundary.of(index, "com/example/Absent"),
                "链上真缺的中间类必须仍然产缺口");
        assertEquals(
                HostClassBoundary.Kind.UNRESOLVED,
                HostClassBoundary.of(index, "java/lang/NotARealPlatformClass"),
                "平台前缀不等于边界：JVM 里读不到它，那是我们的盲区，不是终点");
    }

    private static Path jarWith(Path directory, Map<String, String> superTypes) throws IOException {
        Path jar = directory.resolve("host.jar");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : superTypes.entrySet()) {
            entries.put(entry.getKey() + ".class", classBytes(entry.getKey(), entry.getValue()));
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue());
                zip.closeEntry();
            }
        }
        return jar;
    }

    private static byte[] classBytes(String internalName, String superName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superName, null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
