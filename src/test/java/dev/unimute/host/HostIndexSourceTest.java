package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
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
 * 接缝的索引建源：客户端 jar + 版本 json 声明的库，库里的父类必须真的进索引。
 *
 * <p>为什么这条值得单独一条用例：接缝原先走「把宿主类改写到临时目录再索引」，那条路不带库，
 * 于是继承链经过 netty、brigadier 这类库类型时断掉，注入目标被判成「继承推断不支持」——
 * 那是我们自己类表不全，报出来却是模组的问题。判据要能区分「库没进索引」与「类真的不存在」，
 * 所以这里既数类，也按成员描述去查一个只在库里声明的成员。
 */
class HostIndexSourceTest {

    @Test
    void libraryClassesJoinTheHostIndex(@TempDir Path directory) throws IOException {
        Path hostJar = jar(directory.resolve("client.jar"),
                Map.of("a/A", classBytes("a/A", "b/B", "own", "()V")));
        Path libraryJar = jar(directory.resolve("netty.jar"),
                Map.of("b/B", classBytes("b/B", "java/lang/Object", "inherited", "()V")));
        Path mappings = tiny(directory);

        List<String> log = new ArrayList<>();
        JarInjectionTargetRegistry index =
                LoaderMain.intermediaryIndex(hostJar, mappings, List.of(libraryJar), log::add);

        assertEquals(2, index.size(), "宿主类与库里的父类都必须在索引里: " + log);
        assertInstanceOf(InjectionTargetRegistry.Resolution.Resolved.class,
                index.resolve("b.B", "inherited()V"), "只声明在库里的成员必须解析得到: " + log);
        assertTrue(log.contains("host-index coverage=HOST_COMPLETE libs=1 source=client-jar+libraries"
                        + " provenance=none indexed=2"),
                "视野自述必须与真正建出来的索引一致: " + log);
    }

    @Test
    void libraryDuplicatesAreDroppedPerClassAndLogged(@TempDir Path directory) throws IOException {
        Path hostJar = jar(directory.resolve("client.jar"),
                Map.of("a/A", classBytes("a/A", "java/lang/Object", "own", "()V")));
        Path first = jar(directory.resolve("gson-2.10.jar"),
                Map.of("c/C", classBytes("c/C", "java/lang/Object", "older", "()V")));
        Path second = jar(directory.resolve("gson-2.10.1.jar"),
                Map.of("c/C", classBytes("c/C", "java/lang/Object", "newer", "()V"),
                        "c/D", classBytes("c/D", "java/lang/Object", "extra", "()V")));
        Path mappings = tiny(directory);

        List<String> log = new ArrayList<>();
        JarInjectionTargetRegistry index =
                LoaderMain.intermediaryIndex(hostJar, mappings, List.of(first, second), log::add);

        assertTrue(log.contains("shadowed c/C from gson-2.10.1.jar"), "被遮蔽的类必须逐条点名: " + log);
        assertInstanceOf(InjectionTargetRegistry.Resolution.Resolved.class,
                index.resolve("c.C", "older()V"), "先到者胜：保留的是前一份的字节: " + log);
        assertInstanceOf(InjectionTargetRegistry.Resolution.Resolved.class,
                index.resolve("c.D", "extra()V"),
                "只丢重复的那几条类，不同名的不许跟着消失: " + log);
    }

    @Test
    void emptyLibraryListStillReportsItsOwnSource(@TempDir Path directory) throws IOException {
        Path hostJar = jar(directory.resolve("client.jar"),
                Map.of("a/A", classBytes("a/A", "java/lang/Object", "own", "()V")));
        Path mappings = tiny(directory);

        List<String> log = new ArrayList<>();
        LoaderMain.intermediaryIndex(hostJar, mappings, List.of(), log::add);

        assertTrue(log.contains("host-index coverage=HOST_COMPLETE libs=0 source=client-jar"
                        + " provenance=none indexed=1"),
                "没有库时不许把 source 写成 client-jar+libraries: " + log);
    }

    private static Path tiny(Path directory) throws IOException {
        Path mappings = directory.resolve("mappings.tiny");
        // 一条恒等类行：Tiny v2 里没有类行会被判成「映射空」，而本用例验的是建源而不是映射。
        Files.writeString(mappings, "tiny\t2\t0\tofficial\tintermediary\nc\ta/A\ta/A\n",
                StandardCharsets.UTF_8);
        return mappings;
    }

    private static Path jar(Path target, Map<String, byte[]> classes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>(classes);
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey() + ".class"));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return target;
    }

    private static byte[] classBytes(String internalName, String superName, String method, String descriptor) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superName, null);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 1);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
