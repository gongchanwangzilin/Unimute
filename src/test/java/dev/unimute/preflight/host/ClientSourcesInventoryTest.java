package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 「库清单」这一格的三态：<b>没拿到清单</b> / <b>拿到了一份空清单</b> / <b>拿到了 N 条</b>。
 *
 * <p>为什么这三件事必须分开：{@code COMPLETE} 是「本版本确实没有这个类」的举证门槛，而它的证据是
 * **清单解析过了**，不是**数大于零**。把两者压成一个 {@code > 0}，零库版本会在建索引时抛异常——
 * 一次正常启动落进 {@code EXIT=3} 那一档，外部看起来是加载器崩了。
 *
 * <p>这也正是这个入口自己的注释一直在说、却没有任何参数能说出来的那句话。
 */
class ClientSourcesInventoryTest {

    private static final String ENTITY = "net/minecraft/Entity";

    @Test
    void noLibraryListMeansUnknownCountAndIncompleteCoverage(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientSources(
                sources(directory, List.of()), naming(directory), null);

        assertEquals(ClassCoverage.INCOMPLETE, registry.classCoverage(ENTITY),
                "没拿到清单就不许声称「这个类本版本确实没有」: " + registry.attributionEvidence(ENTITY));
        assertTrue(registry.libraryJarCount().isEmpty(),
                "没拿到清单 = 未知，不是 0；0 是「拿到了、里面一条都没有」: " + registry.libraryJarCount());
        assertTrue(registry.libraryInventory().isEmpty(), "这一格必须是空的，才与「零条」分得开");
        assertTrue(registry.attributionEvidence(ENTITY).contains("libs=?"),
                "未知印 ?，不印 0: " + registry.attributionEvidence(ENTITY));
    }

    @Test
    void anExplicitlyEmptyListCountsAsZeroNotAsUnknown(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientSources(
                sources(directory, List.of()), naming(directory), null, new JarInjectionTargetRegistry.LibraryInventory(0, 0));

        assertEquals(ClassCoverage.INCOMPLETE, registry.classCoverage(ENTITY),
                "COMPLETE 还要求制品表问过；这一条测的是它没被库清单那一关挡住: "
                        + registry.attributionEvidence(ENTITY));
        assertEquals(OptionalInt.of(0), registry.libraryJarCount(), "零条是一个事实，要印 0 而不是 ?");
        assertEquals(
                "coverage=INCOMPLETE libs=0 source=client-jar provenance=present",
                registry.attributionEvidence(ENTITY),
                "建源要说成 client-jar：索引里一条库条目都没有，写 client-jar+libraries 会让人以为有");
        assertTrue(
                registry.indexProvenance().sourceDigest().isPresent(),
                "清单是我们真读过的，指纹就该在手上: " + registry.indexProvenance().line());
    }

    @Test
    void parsedLibrariesAreCountedSeparatelyFromTheDeclaredRows(@TempDir Path directory) throws IOException {
        Path library = jar(directory.resolve("netty.jar"), Map.of("io/netty/B", classBytes("io/netty/B", "java/lang/Object")));
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientSources(
                sources(directory, List.of(library)),
                naming(directory),
                null,
                new JarInjectionTargetRegistry.LibraryInventory(2, 1));

        assertEquals(2, registry.size(), "客户端 jar 与那一件库都要进索引: " + registry.size());
        assertEquals(OptionalInt.of(1), registry.libraryJarCount(), "解析数印 1");
        assertEquals(
                new JarInjectionTargetRegistry.LibraryInventory(2, 1),
                registry.libraryInventory().orElseThrow(),
                "声明 2 条、解析 1 件：两个数分开留着，缺口才看得出来");
        assertEquals(
                "coverage=INCOMPLETE libs=1 source=client-jar+libraries provenance=present",
                registry.attributionEvidence(ENTITY),
                "有库时建源才是 client-jar+libraries");
    }

    @Test
    void coverageComesFromTheDataNotFromHandingOverAnInventory(@TempDir Path directory) throws IOException {
        List<HostClassIndex.IndexSource> sources =
                sources(directory, List.of(jar(directory.resolve("netty.jar"),
                        Map.of("io/netty/B", classBytes("io/netty/B", "java/lang/Object")))));
        HostClassIndex artifacts = HostClassIndex.ofJar(
                jar(directory.resolve("mod.jar"), Map.of("m/M", classBytes("m/M", "java/lang/Object"))));

        JarInjectionTargetRegistry complete = JarInjectionTargetRegistry.fromClientSources(
                        sources,
                        naming(directory),
                        null,
                        new JarInjectionTargetRegistry.LibraryInventory(1, 1))
                .withArtifactClasses(artifacts);
        assertEquals(
                ClassCoverage.COMPLETE,
                complete.classCoverage(ENTITY),
                "声明 1 条、解析 1 件：这才有资格说「本版本确实没有这个类」: " + complete.attributionEvidence(ENTITY));

        JarInjectionTargetRegistry partial = JarInjectionTargetRegistry.fromClientSources(
                        sources,
                        naming(directory),
                        null,
                        new JarInjectionTargetRegistry.LibraryInventory(2, 1))
                .withArtifactClasses(artifacts);
        assertEquals(
                ClassCoverage.INCOMPLETE,
                partial.classCoverage(ENTITY),
                "声明 2 条、只解析到 1 件：少的那一件就是「我们没看全」，不许判模组有罪: "
                        + partial.attributionEvidence(ENTITY));
        assertEquals(
                new JarInjectionTargetRegistry.LibraryInventory(2, 1),
                partial.libraryInventory().orElseThrow(),
                "两个数都要留着，缺口才印得出来");
        assertTrue(
                partial.attributionEvidence(ENTITY).contains("libs=1"),
                "libs 印解析数（1），声明数（2）由 libraryInventory() 单独给出: "
                        + partial.attributionEvidence(ENTITY));
    }

    @Test
    void moreResolvedLibrariesThanDeclaredIsRefusedAsAnInconsistentFact() {
        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> new JarInjectionTargetRegistry.LibraryInventory(1, 2));
        assertTrue(failure.getMessage().contains("不是同一份清单的事实"), failure.getMessage());
    }

    private static List<HostClassIndex.IndexSource> sources(Path directory, List<Path> libraries) throws IOException {
        List<HostClassIndex.IndexSource> sources = new java.util.ArrayList<>();
        sources.add(HostClassIndex.IndexSource.host(
                jar(directory.resolve("client.jar"), Map.of("epq", classBytes("epq", "java/lang/Object")))));
        for (Path library : libraries) {
            sources.add(HostClassIndex.IndexSource.host(library));
        }
        return sources;
    }

    private static HostNameMappings naming(Path directory) throws IOException {
        Path tiny = directory.resolve("mappings.tiny");
        // 恒等类行：Tiny v2 里没有类行会被判成「映射空」，而这里验的是建源。
        Files.writeString(tiny, "tiny\t2\t0\tofficial\tintermediary\nc\tepq\tepq\n", StandardCharsets.UTF_8);
        return HostNameMappings.fromTinyV2("intermediary", tiny);
    }

    private static Path jar(Path target, Map<String, byte[]> classes) throws IOException {
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> entry : classes.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey() + ".class"));
                out.write(entry.getValue());
                out.closeEntry();
            }
        }
        return target;
    }

    private static byte[] classBytes(String internalName, String superName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, superName, null);
        MethodVisitor body = writer.visitMethod(Opcodes.ACC_PUBLIC, "own", "()V", null, null);
        body.visitCode();
        body.visitInsn(Opcodes.RETURN);
        body.visitMaxs(0, 1);
        body.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
