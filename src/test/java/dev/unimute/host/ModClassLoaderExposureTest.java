package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@link ModClassLoader} 的暴露面：**这个加载器服务的类是一个整集**，不是只给「按名字猜得到的那几个」。
 *
 * <p>为什么这条重要：索引与注入视野要回答「这批制品里到底有哪些类」。只提供按名查询时，漏掉的类会被
 * 读成「不存在」——那正是把正常模组判成缺陷的那条路（{@code CLASS_UNRESOLVED} 就这么错过）。
 *
 * <p>两条方向都验：整集里有的名字 → 字节拿得到、且和制品里的字节一致；没有的名字 →
 * {@code classBytesOf} 按约定返回 {@code null}（不抛）。
 */
class ModClassLoaderExposureTest {

    private static final String PROBE = "com/example/expose/ExposeProbe";

    @Test
    void loadedClassNamesIsTheWholeSetAndBytesComeFromTheSameJar(@TempDir Path directory) throws IOException {
        byte[] bytes = probeBytes();
        Path jar = jar(directory, bytes);
        try (ModClassLoader loader = ModClassLoader.open("exposemod", jar,
                ModClassLoaderExposureTest.class.getClassLoader())) {
            assertTrue(loader.loadedClassNames().contains(PROBE),
                    "整集里必须包含制品里真的有的那个类: " + loader.loadedClassNames());
            assertEquals(1, loader.loadedClassNames().size(),
                    "夹具只有一个类，整集就只该有一条（多出来的说明枚举口径不对）: " + loader.loadedClassNames());

            byte[] read = loader.classBytesOf(PROBE);
            assertNotNull(read, "整集里有的类必须能取到字节");
            assertEquals(bytes.length, read.length, "取到的字节必须来自同一个制品条目");

            assertNull(loader.classBytesOf("com/example/expose/Absent"),
                    "没有的类按约定返回 null（不是抛，也不是空数组）: " + loader.loadedClassNames());
        }
    }

    /** 制品打不开时不许给一个空集：空集的含义是「这个模组一个类都没有」，那是事实层面的谎。 */
    @Test
    void unreadableArtifactFailsLoudlyInsteadOfReturningAnEmptySet(@TempDir Path directory) throws IOException {
        Path broken = directory.resolve("broken.jar");
        Files.write(broken, "not a jar".getBytes(StandardCharsets.UTF_8));
        ModClassLoader loader = ModClassLoader.open("brokenmod", broken,
                ModClassLoaderExposureTest.class.getClassLoader());
        try {
            assertThrows(IllegalStateException.class, loader::loadedClassNames,
                    "读不开就说读不开，不许返回空集");
        } finally {
            loader.close();
        }
    }

    private static Path jar(Path directory, byte[] bytes) throws IOException {
        Path jar = directory.resolve("exposemod.jar");
        Files.createDirectories(directory);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("fabric.mod.json"));
            out.write("{\"schemaVersion\":1,\"id\":\"exposemod\",\"version\":\"1.0.0\"}"
                    .getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
            out.putNextEntry(new ZipEntry(PROBE + ".class"));
            out.write(bytes);
            out.closeEntry();
        }
        return jar;
    }

    private static byte[] probeBytes() {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(
                org.objectweb.asm.ClassWriter.COMPUTE_FRAMES | org.objectweb.asm.ClassWriter.COMPUTE_MAXS);
        writer.visit(org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_SUPER,
                PROBE, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
