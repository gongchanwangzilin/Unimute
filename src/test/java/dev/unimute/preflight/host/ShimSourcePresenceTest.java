package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 垫片面在索引里**存在过**：要么真的有垫片源并进来了，要么报表把缺席的原因写出来。
 *
 * <p>这条拦的是「建了但没人用」那一类：索引 jar 由 {@link HostIndexJarBuilder} 带着
 * {@code META-INF/unimute-shim-classes.tsv} 发布，而消费方{@code HostClassIndex.ofSources} 从不读它，
 * 于是从索引 jar 建出来的索引把垫片类一律当宿主字节原文——「垫片少一个成员」会被判成「宿主没有这个成员」，
 * 最后记到模组头上。两种结局都必须可分辨：在场时报 {@code state=present} 并点名，缺席时报
 * {@code state=absent reason=…}，不许留一个看不出所以然的 {@code 0}。
 */
class ShimSourcePresenceTest {

    private static final String HOST_CLASS = "net.minecraft.class_100";
    private static final String HOST_INTERNAL = "net/minecraft/class_100";
    private static final String SHIM_CLASS = "net.minecraftforge.common.extensions.IForgeBlockState";
    private static final String SHIM_INTERNAL = "net/minecraftforge/common/extensions/IForgeBlockState";

    @Test
    void aJarThatDeclaresItsShimClassesIsReadAsShimsAndNamedInTheLine(@TempDir Path directory) throws IOException {
        Path indexJar = jarWithShimManifest(directory, HostIndexJarBuilder.SHIM_ENTRY, SHIM_CLASS);

        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.host(indexJar)));

        assertEquals(1, index.shimFaceClasses(), "声明了 1 个垫片类，库存就该是 1：读不到清单等于垫片面在索引里不存在");
        assertEquals(
                HostClassIndex.SourceKind.SHIM,
                index.kindOf(SHIM_CLASS).orElseThrow(),
                "清单里点名的类要重标成 SHIM，否则消费方会把垫片面的成员表当字节原文");
        assertEquals(
                HostClassIndex.MemberCoverage.PARTIAL,
                index.memberCoverage(SHIM_CLASS),
                "垫片类的成员表按构造不全，覆盖必须是 PARTIAL");
        assertEquals(
                HostClassIndex.MemberCoverage.COMPLETE,
                index.memberCoverage(HOST_CLASS),
                "没被点名的那一类仍是宿主字节，覆盖仍是 COMPLETE");

        String line = index.shimFaceLine();
        assertTrue(line.contains("shim.face.classes=1"), "库存条数要出现在自证行里: " + line);
        assertTrue(line.contains("state=present"), "在场必须是 present，不能只印一个数: " + line);
        assertTrue(line.contains(SHIM_CLASS), "在场要点名到具体类，否则看报表的人无法复核: " + line);
    }

    @Test
    void theVerifiedSheetUpgradesTheDeclaredClassWithoutBeingDowngraded(@TempDir Path directory) throws IOException {
        Path indexJar = jarWithShimManifest(directory, HostIndexJarBuilder.SHIM_COMPLETE_ENTRY, SHIM_CLASS);

        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.host(indexJar)));

        assertEquals(
                HostClassIndex.MemberCoverage.COMPLETE,
                index.memberCoverage(SHIM_CLASS),
                "产出方声明成员面已核全的类要升到 COMPLETE，不许被整片 PARTIAL 再盖回去");
        assertEquals(HostClassIndex.SourceKind.SHIM_VERIFIED, index.kindOf(SHIM_CLASS).orElseThrow());
    }

    @Test
    void aShimSourcePassedDirectlyIsIndexedAsShimFace(@TempDir Path directory) throws IOException {
        Path shimJar = jar(directory.resolve("unimute-loader.jar"), null, "", SHIM_CLASS);

        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.shim(shimJar)));

        assertEquals(1, index.shimFaceClasses(), "直接给垫片源时也要进垫片面库存——这是这个工厂唯一的存在理由");
        assertEquals(HostClassIndex.SourceKind.SHIM, index.kindOf(SHIM_CLASS).orElseThrow());
        assertEquals(HostClassIndex.MemberCoverage.PARTIAL, index.memberCoverage(SHIM_CLASS));
        assertTrue(index.shimFaceLine().contains("state=present"));
    }

    @Test
    void anIndexWithoutAnyShimSourceSaysWhyThereIsNothing(@TempDir Path directory) throws IOException {
        Path indexJar = jar(directory.resolve("index.jar"), null, "", HOST_CLASS);

        HostClassIndex index = HostClassIndex.ofSources(List.of(HostClassIndex.IndexSource.host(indexJar)));

        assertEquals(0, index.shimFaceClasses(), "这份索引里确实没有垫片来源");
        String line = index.shimFaceLine();
        assertTrue(line.contains("state=absent"), "缺席要写成 absent，不许只留一个 0: " + line);
        assertTrue(line.contains("reason=no-shim-source"), "缺席必须带原因，否则分不清「没有」与「没读到」: " + line);
        assertFalse(line.contains("state=present"), "缺席的形态不许自己带上在场字样: " + line);
    }

    private static Path jarWithShimManifest(Path directory, String manifestEntry, String declaredClass)
            throws IOException {
        return jar(directory.resolve("index.jar"), manifestEntry, declaredClass + "\n", SHIM_CLASS, HOST_CLASS);
    }

    /** @param manifestEntry 清单条目名；{@code null} 表示这份 jar 不带清单 */
    private static Path jar(Path jarFile, String manifestEntry, String manifestBody, String... internalNames)
            throws IOException {
        Path classes = Files.createDirectories(jarFile.getParent().resolve("classes-" + internalNames.length));
        for (String internalName : internalNames) {
            writeClass(classes, internalName);
        }
        try (OutputStream out = Files.newOutputStream(jarFile);
                JarOutputStream jar = new JarOutputStream(out);
                Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                jar.putNextEntry(new JarEntry(
                        classes.relativize(file).toString().replace(java.io.File.separatorChar, '/')));
                jar.write(Files.readAllBytes(file));
                jar.closeEntry();
            }
            if (manifestEntry != null) {
                jar.putNextEntry(new JarEntry(manifestEntry));
                jar.write(manifestBody.getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return jarFile;
    }

    private static void writeClass(Path root, String internalName) throws IOException {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(
                org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_SUPER,
                internalName,
                null,
                "java/lang/Object",
                null);
        writer.visitEnd();
        Path target = root.resolve(internalName + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
