package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 库清单里同名类：真启动时 JVM 只用第一个能加载到的那份，我们照做但必须留痕；宿主重名照旧拒绝。
 *
 * <p>两个 gson 同时在 classpath 上是现实（模组自带一份、宿主也带一份）。为这个差别把启动判成失败，
 * 等于把能跑的包判死；静默丢掉第二份又会让「某个库没进索引」变成一笔查不出来的假账。
 */
class IndexShadowingTest {

    @Test
    void secondLibraryCopyWithDifferentFactsKeepsTheFirstAndRecordsTheShadow(@TempDir Path dir) throws IOException {
        Path first = jar(dir, "gson-2.8.9.jar", Map.of("com/google/gson/Gson", new String[] {"toJson"}));
        Path second = jar(dir, "gson-2.10.jar", Map.of("com/google/gson/Gson", new String[] {"toJson", "fromJson"}));

        HostClassIndex index = HostClassIndex.ofSources(List.of(
                HostClassIndex.IndexSource.library(first), HostClassIndex.IndexSource.library(second)));

        assertEquals(
                HostClassIndex.SourceKind.LIBRARY,
                index.kindOf("com.google.gson.Gson").orElseThrow(),
                "库提供的类属于库，即使只保留了一份也仍是库级事实");
        assertTrue(
                index.declaredMethods("com.google.gson.Gson").orElseThrow().contains("toJson()V"),
                "先到的库那份必须原样留下，不能被后到的覆盖");
        assertEquals("com.google.gson.Gson", index.shadowed().get(0).className());
        assertEquals(index.originOf("com.google.gson.Gson").orElseThrow(), index.shadowed().get(0).keptSource());
        assertTrue(
                index.shadowed().get(0).line().contains("gson-2.10.jar"),
                "台账行必须点名被丢弃的那份，否则丢类无从追查: " + index.shadowed().get(0).line());
    }

    @Test
    void identicalLibraryCopiesRecordNothing(@TempDir Path dir) throws IOException {
        Path first = jar(dir, "guava-31.jar", Map.of("com/google/common/Collect", new String[] {"of"}));
        Path second = jar(dir, "guava-31-copy.jar", Map.of("com/google/common/Collect", new String[] {"of"}));

        HostClassIndex index = HostClassIndex.ofSources(List.of(
                HostClassIndex.IndexSource.library(first), HostClassIndex.IndexSource.library(second)));

        assertTrue(index.shadowed().isEmpty(), "事实一致的重复副本没有丢弃任何东西，不该记遮蔽: " + index.shadowed());
    }

    @Test
    void hostAndLibraryCopyOfTheSameClassIsStillRejected(@TempDir Path dir) throws IOException {
        Path host = jar(dir, "client.jar", Map.of("net/minecraft/Foo", new String[] {"tick"}));
        Path library = jar(dir, "shadow-lib.jar", Map.of("net/minecraft/Foo", new String[] {"tick", "render"}));

        assertThrows(
                HostClassIndex.ConflictingClassException.class,
                () -> HostClassIndex.ofSources(List.of(
                        HostClassIndex.IndexSource.host(host), HostClassIndex.IndexSource.library(library))),
                "宿主与库同名且事实不同时没有 classpath 先到者语义可依，必须拒绝");
        assertThrows(
                HostClassIndex.ConflictingClassException.class,
                () -> HostClassIndex.ofSources(List.of(
                        HostClassIndex.IndexSource.library(library), HostClassIndex.IndexSource.host(host))),
                "顺序反过来也一样：冲突判定不能取决于谁先被读进索引");
    }

    private static Path jar(Path dir, String name, Map<String, String[]> classes) throws IOException {
        Path jar = dir.resolve(name);
        try (OutputStream raw = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(raw)) {
            for (Map.Entry<String, String[]> declared : classes.entrySet()) {
                zip.putNextEntry(new ZipEntry(declared.getKey() + ".class"));
                zip.write(classBytes(declared.getKey(), declared.getValue()));
                zip.closeEntry();
            }
        }
        return jar;
    }

    private static byte[] classBytes(String internalName, String[] methods) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        for (String method : methods) {
            MethodVisitor visitor = writer.visitMethod(Opcodes.ACC_PUBLIC, method, "()V", null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 1);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
