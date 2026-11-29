package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry.ClassCoverage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 覆盖度三档必须各自有产出条件，且 {@link ClassCoverage#COMPLETE} 的每一条前提都能指着说清。
 *
 * <p>这条回答只影响归因：{@code COMPLETE} 才允许把「查不到」说成「本版本没有这个类」（模组缺陷），
 * 其余一律是我们没看清（加载器缺陷）。所以这里的重点不是「有枚举值」，而是
 * **哪一个建源走到哪一档，以及拿什么证明它**。
 */
class ClassCoverageTest {

    private static final String MOJMAP = "mojmap";
    private static final String INTERMEDIARY = "intermediary";

    @Test
    void clientJarWithResolvedLibraryListIsCompleteAndTheLibrariesAreReallyInTheIndex(@TempDir Path directory)
            throws IOException {
        Path clientJar = jarWith(directory, "client.jar", "epq", "java/lang/Object", "tick:()V");
        Path netty = jarWith(directory, "netty.jar", "io/netty/channel/SimpleChannelInboundHandler", "java/lang/Object");
        Path guava = jarWith(directory, "guava.jar", "com/google/common/collect/ImmutableList", "java/lang/Object");
        Path libraryList = Files.writeString(
                directory.resolve("libraries.txt"), netty + "\n" + guava + "\n", StandardCharsets.UTF_8);

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientJarWithLibraries(
                clientJar, mojmap(directory), tiny(directory), tsrg(directory), libraryList);

        // 判定翻转（主 AI 2026-11-30，主导者批）：classCoverage 曾经是常量、现在是结论——
        // 宿主索引完整但没接制品表时只能答 INCOMPLETE：那时我们没问过「这个类会不会出现在本次某个模组里」，
        // 就证明不了「本版本没有它」。正方向没丢：同一条断言的正例写进了 CoverageRequiresArtifactTableTest。
        assertEquals(ClassCoverage.INCOMPLETE, registry.classCoverage("net/minecraft/world/entity/Entity"));
        assertEquals(
                2,
                registry.libraryJarCount().getAsInt(),
                "COMPLETE 的前提是「清单里每个 jar 都进了索引」；这个数就是那句话的证据");
        assertEquals(
                Set.of("net.minecraft.world.entity.Entity", "io.netty.channel.SimpleChannelInboundHandler",
                        "com.google.common.collect.ImmutableList"),
                registry.index().classNames(),
                "库不是「被声明收下了」，而是真的在索引里；少了任何一类源，COMPLETE 就无从谈起");
        assertInstanceOf(
                JarInjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve("net/minecraft/world/entity/Entity", "tick()V"),
                "完整索引仍然要能真答复，覆盖度不是替代解析的结论");
    }

    @Test
    void libraryListNamingAMissingJarIsRefusedRatherThanReportedAsComplete(@TempDir Path directory)
            throws IOException {
        Path clientJar = jarWith(directory, "client.jar", "epq", "java/lang/Object", "tick:()V");
        Path libraryList = Files.writeString(
                directory.resolve("libraries.txt"),
                directory.resolve("not-downloaded.jar") + "\n",
                StandardCharsets.UTF_8);

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> JarInjectionTargetRegistry.fromClientJarWithLibraries(
                        clientJar, mojmap(directory), tiny(directory), tsrg(directory), libraryList));
        assertTrue(
                failure.getMessage().contains("库清单里的 jar 不存在"),
                "库加载失败必须当场响亮，不许降级成「本版本没有这个类」: " + failure.getMessage());
    }

    @Test
    void emptyLibraryListIsRefusedInsteadOfBeingReadAsNoLibrariesAtAll(@TempDir Path directory)
            throws IOException {
        Path clientJar = jarWith(directory, "client.jar", "epq", "java/lang/Object", "tick:()V");
        Path libraryList = Files.writeString(
                directory.resolve("libraries.txt"), "# 加载器什么都没写进来\n", StandardCharsets.UTF_8);

        IllegalArgumentException failure = assertThrows(
                IllegalArgumentException.class,
                () -> JarInjectionTargetRegistry.fromClientJarWithLibraries(
                        clientJar, mojmap(directory), tiny(directory), tsrg(directory), libraryList));
        assertTrue(
                failure.getMessage().contains("库清单是空的"),
                "空清单等于宣称「这个版本没有库」，那是我们没取到，不是事实: " + failure.getMessage());
    }

    @Test
    void clientJarWithoutALibraryListStaysIncomplete(@TempDir Path directory) throws IOException {
        Path clientJar = jarWith(directory, "client.jar", "epq", "java/lang/Object", "tick:()V");

        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientJar(
                clientJar, mojmap(directory), tiny(directory));

        assertEquals(
                ClassCoverage.INCOMPLETE,
                registry.classCoverage("net/minecraft/world/entity/Entity"),
                "这条入口没有收库的步骤，查不到库类型不构成「目标不存在」");
        assertEquals(0, registry.libraryJarCount().getAsInt(), "取到了、就是零个：与「没取到」是两个值");
    }

    @Test
    void hostJarWithProjectionStaysIncomplete(@TempDir Path directory) throws IOException {
        Path hostJar = jarWith(directory, "host.jar", "epq", "java/lang/Object", "tick:()V");

        JarInjectionTargetRegistry registry =
                JarInjectionTargetRegistry.fromHostJarWithProjection(hostJar, mojmap(directory), tiny(directory));

        assertEquals(ClassCoverage.INCOMPLETE, registry.classCoverage("net/minecraft/world/entity/Entity"));
    }

    @Test
    void callerBuiltIndexAndClassDirectoriesStayUnknown(@TempDir Path directory) throws IOException {
        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/Entity", "java/lang/Object", "tick:()V");
        HostClassIndex index = HostClassIndex.ofClassesDirectory(classes);

        assertEquals(
                ClassCoverage.UNKNOWN,
                JarInjectionTargetRegistry.withIndex(index, null).classCoverage("net/minecraft/Entity"),
                "调用方自建的索引可能还装了参评集制品，我们无法替它声称宿主类是完整的");
        assertEquals(
                ClassCoverage.UNKNOWN,
                new JarInjectionTargetRegistry(index).classCoverage("net/minecraft/Entity"),
                "没表态的注册表不许被当成完整");
        assertEquals(ClassCoverage.UNKNOWN, JarInjectionTargetRegistry.fromClassesDirectory(classes)
                .classCoverage("net/minecraft/Entity"));
    }

    @Test
    void evidenceLineAgreesWithTheAccessorsItPrints(@TempDir Path directory) throws IOException {
        Path clientJar = jarWith(directory, "client.jar", "epq", "java/lang/Object", "tick:()V");
        Path netty = jarWith(directory, "netty.jar", "io/netty/channel/SimpleChannelInboundHandler", "java/lang/Object");
        Path libraryList = Files.writeString(directory.resolve("libraries.txt"), netty + "\n", StandardCharsets.UTF_8);
        JarInjectionTargetRegistry registry = JarInjectionTargetRegistry.fromClientJarWithLibraries(
                clientJar, mojmap(directory), tiny(directory), tsrg(directory), libraryList);

        String target = "net/minecraft/world/entity/Entity";
        assertEquals(
                "coverage=" + registry.classCoverage(target) + " libs=" + registry.libraryJarCount().getAsInt() + " "
                        + registry.indexSource().describe(),
                registry.attributionEvidence(target),
                "证据行与单独访问器必须在同一次快照上一致：谁哪天把建源自述缓存了，这一行就会开始自相矛盾");
    }

    @Test
    void indexOriginNamesTheBuildSourceAndWhetherTheIndexCanSelfEvidence(@TempDir Path directory) throws IOException {
        Path clientJar = jarWith(directory, "client.jar", "epq", "java/lang/Object", "tick:()V");
        Path netty = jarWith(directory, "netty.jar", "io/netty/channel/SimpleChannelInboundHandler", "java/lang/Object");
        Path libraryList = Files.writeString(directory.resolve("libraries.txt"), netty + "\n", StandardCharsets.UTF_8);

        JarInjectionTargetRegistry withLibraries = JarInjectionTargetRegistry.fromClientJarWithLibraries(
                clientJar, mojmap(directory), tiny(directory), tsrg(directory), libraryList);
        assertEquals(
                // 判定翻转（主 AI 2026-11-30，主导者同批说明过）：客户端 jar + 库清单这条建源现在
                // 算真指纹（逐文件 sha256 按名排序再哈一次），所以它自证 provenance=present；
                // 从前这里答 none，是因为那时还没有指纹可算。
                "source=client-jar+libraries provenance=present",
                withLibraries.indexSource().describe(),
                "原始客户端 jar + 库清单这条路没有索引 jar，也就没有指纹；不许自称 provenance=present");

        HostIndexJarBuilder.Projection built = HostIndexJarBuilder.project(
                clientJar,
                directory.resolve("out/index.jar"),
                HostNameMappings.fromProguardText(MOJMAP, mojmap(directory)));
        JarInjectionTargetRegistry fromIndexJar = JarInjectionTargetRegistry.fromHostJar(built.jar());
        assertEquals(
                "source=host-jar provenance=present",
                fromIndexJar.indexSource().describe(),
                "我们自己产的索引 jar 必须能被识别出七项 provenance 齐全");
        assertEquals(
                ClassCoverage.INCOMPLETE,
                fromIndexJar.classCoverage("net/minecraft/world/entity/Entity"),
                "索引 jar 自证的是「由哪一版生成器产出」，证明不了「库全在里面」，所以只配 INCOMPLETE");

        Path classes = directory.resolve("classes");
        writeClass(classes, "net/minecraft/Entity", "java/lang/Object", "tick:()V");
        assertEquals(
                "source=classes-dir provenance=none",
                JarInjectionTargetRegistry.fromClassesDirectory(classes).indexSource().describe());
        JarInjectionTargetRegistry caller =
                JarInjectionTargetRegistry.withIndex(HostClassIndex.ofClassesDirectory(classes), null);
        assertTrue(caller.libraryJarCount().isEmpty(), "调用方自建的索引：库数量我们没取到，不许拿 0 冒充");
        assertEquals(
                "coverage=UNKNOWN libs=- source=caller-index provenance=none",
                caller.attributionEvidence("net/minecraft/Entity"),
                "没取到的数印成 -，判决与依据一次成行，调用方拿不到拆开取的机会");
        assertEquals(
                "coverage=COMPLETE libs=1 source=client-jar+libraries provenance=none",
                withLibraries.attributionEvidence("net/minecraft/world/entity/Entity"),
                "归因那一行的完整形态：coverage / libs / source / provenance 缺一不可");
        assertEquals(
                "source=caller-index provenance=none",
                caller.indexSource().describe());
    }

    private static Path mojmap(Path directory) throws IOException {
        return Files.writeString(
                directory.resolve("client-mappings.txt"),
                """
                net.minecraft.world.entity.Entity -> epq:
                    1:1:void <init>() -> <init>
                    2:2:void tick() -> a
                """,
                StandardCharsets.UTF_8);
    }

    private static Path tiny(Path directory) throws IOException {
        return Files.writeString(
                directory.resolve("mappings.tiny"),
                String.join(
                        "\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\tepq\tnet/minecraft/class_340",
                        "\tm\t()V\t<init>\t<init>",
                        "\tm\t()V\ta\tmethod_1811",
                        ""),
                StandardCharsets.UTF_8);
    }

    private static Path tsrg(Path directory) throws IOException {
        return Files.writeString(
                directory.resolve("srg_to_official.tsrg"),
                String.join(
                        "\n",
                        "epq net/minecraft/world/entity/Entity",
                        "\ta m_1811_",
                        ""),
                StandardCharsets.UTF_8);
    }

    private static Path jarWith(Path directory, String name, String className, String superName, String... members)
            throws IOException {
        Path jar = directory.resolve(name);
        try (OutputStream raw = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(raw)) {
            zip.putNextEntry(new ZipEntry(className + ".class"));
            zip.write(classBytes(className, superName, members));
            zip.closeEntry();
        }
        return jar;
    }

    private static void writeClass(Path root, String name, String superName, String... members) throws IOException {
        Path target = root.resolve(name + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, classBytes(name, superName, members));
    }

    private static byte[] classBytes(String name, String superName, String... members) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName, null);
        for (String member : members) {
            int separator = member.indexOf(':');
            MethodVisitor visitor = writer.visitMethod(
                    Opcodes.ACC_PUBLIC, member.substring(0, separator), member.substring(separator + 1), null, null);
            visitor.visitCode();
            visitor.visitInsn(Opcodes.RETURN);
            visitor.visitMaxs(0, 1);
            visitor.visitEnd();
        }
        writer.visitEnd();
        return writer.toByteArray();
    }
}
