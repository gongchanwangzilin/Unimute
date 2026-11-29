package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 把参评集里的制品并进索引：来源要能分清、同名冲突要拒绝、内嵌 jar 要能进去。
 *
 * <p>这三条都不是「顺手做对就好」的细节：分不清来源，「宿主漏了」与「模组缺类」会混成一栏；
 * 冲突靠取舍合并，错误就埋进索引里；Fabric bundle 的子模块类只在内嵌 jar 里，扫外层等于白扫。
 */
class HostArtifactIndexTest {

    @Test
    void artifactClassesAreIndexedAndSayTheyComeFromTheArtifact(@TempDir Path dir) throws IOException {
        Path jar = jar(dir, "sodium.jar", java.util.Map.of("me/jellysquid/Renderer", new String[] {"render"}));

        HostClassIndex index = HostClassIndex.ofSources(
                List.of(HostClassIndex.IndexSource.artifact("sodium", jar)));

        assertTrue(index.declaresClass("me.jellysquid.Renderer"));
        assertEquals(HostClassIndex.SourceKind.ARTIFACT, index.kindOf("me.jellysquid.Renderer").orElseThrow());
        assertEquals("sodium", index.originOf("me.jellysquid.Renderer").orElseThrow());
    }

    @Test
    void hostWinsWhenTheSameClassIsAlsoShippedByAnArtifact(@TempDir Path dir) throws IOException {
        Path host = jar(dir, "host.jar", java.util.Map.of("net/minecraft/Foo", new String[] {"tick"}));
        Path artifact = jar(dir, "mod.jar", java.util.Map.of("net/minecraft/Foo", new String[] {"tick"}));

        HostClassIndex index = HostClassIndex.ofSources(List.of(
                HostClassIndex.IndexSource.host(host), HostClassIndex.IndexSource.artifact("mod", artifact)));

        assertEquals(
                HostClassIndex.SourceKind.HOST,
                index.kindOf("net.minecraft.Foo").orElseThrow(),
                "宿主里有的类属于宿主提供，不因为某个制品也带了一份就降级成制品提供");
    }

    @Test
    void sameClassWithDifferentBytecodeIsRejectedNamingBothSides(@TempDir Path dir) throws IOException {
        Path first = jar(dir, "first.jar", java.util.Map.of("a/Same", new String[] {"one"}));
        Path second = jar(dir, "second.jar", java.util.Map.of("a/Same", new String[] {"two"}));

        HostClassIndex.ConflictingClassException conflict = assertThrows(
                HostClassIndex.ConflictingClassException.class,
                () -> HostClassIndex.ofSources(List.of(
                        HostClassIndex.IndexSource.artifact("first", first),
                        HostClassIndex.IndexSource.artifact("second", second))));

        assertTrue(conflict.getMessage().contains("first"), "冲突信息必须点名第一个来源: " + conflict.getMessage());
        assertTrue(conflict.getMessage().contains("second"), "冲突信息必须点名第二个来源: " + conflict.getMessage());
    }

    @Test
    void classesInsideANestedBundleJarAreIndexed(@TempDir Path dir) throws IOException {
        Path inner = jar(dir, "fabric-renderer-indigo.jar", java.util.Map.of("net/fabricmc/indigo/ColorHelper", new String[] {"multiply"}));
        Path bundle = dir.resolve("fabric-api.jar");
        try (OutputStream raw = Files.newOutputStream(bundle); ZipOutputStream zip = new ZipOutputStream(raw)) {
            zip.putNextEntry(new ZipEntry("META-INF/jars/fabric-renderer-indigo.jar"));
            zip.write(Files.readAllBytes(inner));
            zip.closeEntry();
        }

        HostClassIndex index = HostClassIndex.ofSources(
                List.of(HostClassIndex.IndexSource.artifact("fabric-api", bundle)));

        assertTrue(
                index.declaresClass("net.fabricmc.indigo.ColorHelper"),
                "Fabric bundle 的子模块类只在内嵌 jar 里，扫外层条目等于没扫");
        assertEquals("fabric-api", index.originOf("net.fabricmc.indigo.ColorHelper").orElseThrow());
    }

    private static Path jar(@TempDir Path dir, String name, java.util.Map<String, String[]> classes) throws IOException {
        Path jar = dir.resolve(name);
        try (OutputStream raw = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(raw)) {
            for (java.util.Map.Entry<String, String[]> declared : classes.entrySet()) {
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
