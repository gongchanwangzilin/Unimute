package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 垫片面覆盖的刻度取**需求面**：分母是「本次加载里被点名过的 distinct 垫片类」，不是库存。
 *
 * <p>拿库存当分母有两个毛病：补 29 个 {@code IForge*} 只动 3.4%（刻度失灵），而且垫片面越大刻度越不动。
 * 两个毛病都长在分母上，所以本类只测分母怎么取，以及「差哪些成员」答得出来。
 */
class ShimCoverageDemandTest {

    private static final String DEMANDED_SHIM = "net.minecraftforge.common.extensions.IForgeBlockState";
    private static final String DEMANDED_SHIM_SECOND = "net.minecraftforge.common.extensions.IForgeBlock";
    private static final String HOST_CLASS = "net.minecraft.class_100";
    private static final String ABSENT_SHIM = "net.minecraftforge.common.extensions.IForgeItem";
    private static final String OUTSIDE_SHIM_PACKAGES = "com/example/NotAShim";

    @Test
    void denominatorCountsOnlyDistinctDemandedShimClasses(@TempDir Path directory) throws IOException {
        HostClassIndex index = index(directory, DEMANDED_SHIM);

        ShimCoverage coverage = ShimCoverage.of(
                index,
                List.of(
                        DEMANDED_SHIM,
                        DEMANDED_SHIM,
                        DEMANDED_SHIM.replace('.', '/'),
                        DEMANDED_SHIM_SECOND,
                        HOST_CLASS,
                        OUTSIDE_SHIM_PACKAGES,
                        "net.minecraft.class_404"));

        assertEquals(2, coverage.demanded(), "分母只收被点名的垫片类：同一个类两套写法与重复点名都只算一次");
        assertEquals(1, coverage.complete(), "声明过成员面核全的那个类算答得上");
        assertEquals(1, coverage.partial(), "没声明的那个垫片类只能算「在场但没证」");
        assertEquals(0, coverage.absent(), "这两个类都在索引里");
        assertEquals(3, coverage.notShim(), "宿主类、垫片包以外的类、以及查不到的宿主类都不进分母");
        assertEquals(
                "shim.demand classes=2 complete=1 partial=1 absent=0 cov=0.5000 skipped.notShim=3",
                coverage.line(),
                "一行自述格式固定：L5 的启动摘要与 UNIM-112 的脚本都按这一行抄");
        assertEquals("shim.face.classes=2", coverage.inventoryLine(), "库存单独一格，不进比值");
        assertFalse(coverage.coversEverythingDemanded(), "还有 1 个没核全就不是全覆盖");
    }

    @Test
    void demandedShimClassMissingFromIndexCountsAgainstUs(@TempDir Path directory) throws IOException {
        HostClassIndex index = index(directory, DEMANDED_SHIM);
        ShimDemand demand = new ShimDemand();
        demand.requestedMember(DEMANDED_SHIM, "method_1()V");
        demand.requestedMember(ABSENT_SHIM, "method_2()V");

        ShimCoverage coverage = demand.coverage(index);

        assertEquals(2, coverage.demanded(), "点名了而索引里没有的垫片包类**也要进分母**");
        assertEquals(1, coverage.complete(), "IForgeBlockState 已声明核全，且它被要的成员真的在");
        assertEquals(0, coverage.partial(), "");
        assertEquals(1, coverage.absent(), "查不到的垫片包点名比 PARTIAL 更差，不能悄悄从分母里消失");
        assertEquals(0, coverage.notShim(), "");
        assertEquals(
                List.of(ABSENT_SHIM + "#method_2()V"),
                coverage.missingMemberLines(),
                "ABSENT 的类上被要过的成员必须逐条列出来——只给计数，下一次补的人还得再查一遍");
    }

    @Test
    void theSameClassDemandedByTwoArtifactsDoesNotGrowTheDenominator(@TempDir Path directory) throws IOException {
        HostClassIndex index = index(directory, DEMANDED_SHIM);

        ShimDemand artifactOne = new ShimDemand();
        artifactOne.requestedMember(DEMANDED_SHIM, "method_1()V");
        artifactOne.requestedMember(DEMANDED_SHIM, "method_1()V");
        ShimDemand artifactTwo = new ShimDemand();
        artifactTwo.requestedMember(DEMANDED_SHIM.replace('.', '/'), "method_1()V");

        ShimCoverage first = artifactOne.coverage(index);
        ShimCoverage both = ShimCoverage.of(
                index,
                Map.of(
                        DEMANDED_SHIM, Set.of("method_1()V"),
                        DEMANDED_SHIM.replace('.', '/'), Set.of("method_1()V")));

        assertEquals(1, first.demanded(), "一件制品点名一个类，分母是 1");
        assertEquals(1, both.demanded(), "两件制品点名同一个类，分母仍是 1 —— 否则 cov 会随装得越多而变");
        assertEquals(first.complete(), both.complete(), "");
        assertEquals(first.partial(), both.partial(), "");
        assertEquals(first.absent(), both.absent(), "");
        assertEquals(first.line(), both.line(), "两件制品点名同一类，整行逐字相同");
    }

    @Test
    void theTwoDemandSourcesGiveDifferentDenominators(@TempDir Path directory) throws IOException {
        HostClassIndex index = index(directory, DEMANDED_SHIM);
        // 来源一：注入表里那几条被实际挂上去的 IForge* 映射（本次装配点到了一个类）。
        ShimDemand fromInjectionTable = new ShimDemand();
        fromInjectionTable.requestedClass(DEMANDED_SHIM);
        // 来源二：真实制品经预检问到的 owner 类（换一件制品，点到的类就不同）。
        ShimDemand fromArtifacts = new ShimDemand();
        fromArtifacts.requestedMember(DEMANDED_SHIM, "method_1()V");
        fromArtifacts.requestedMember(DEMANDED_SHIM_SECOND, "method_2()V");
        fromArtifacts.requestedMember(HOST_CLASS, "method_1()V");

        assertNotEquals(
                fromInjectionTable.coverage(index).demanded(),
                fromArtifacts.coverage(index).demanded(),
                "两种来源给出的 D 必须不同：只有一个来源的产出点，考的通常是从没触发过的那个方向");
        assertEquals(1, fromInjectionTable.coverage(index).demanded(), "");
        assertEquals(2, fromArtifacts.coverage(index).demanded(), "");
    }

    @Test
    void missingMembersAreAnsweredFromTheIndexNotFromTheCaller(@TempDir Path directory) throws IOException {
        HostClassIndex index = index(directory, null);
        ShimDemand demand = new ShimDemand();
        demand.requestedMember(DEMANDED_SHIM, "method_1()V");
        demand.requestedMember(DEMANDED_SHIM, "method_9()V");
        demand.requestedMember(DEMANDED_SHIM, "field_7");

        ShimCoverage coverage = demand.coverage(index);

        assertEquals(1, coverage.demanded(), "同一个类上要三个成员，分母仍是 1（按类去重）");
        assertEquals(1, coverage.partial(), "没声明核全，这个类只能算 PARTIAL");
        assertEquals(
                List.of(DEMANDED_SHIM + "#field_7", DEMANDED_SHIM + "#method_9()V"),
                coverage.missingMemberLines(),
                "差哪些成员由索引的成员表判：要到的那个不列，没到的两个逐条列出且升序");
    }

    @Test
    void declaringTheSurfaceCompleteMovesTheRatio(@TempDir Path directory) throws IOException {
        String[] demanded = {DEMANDED_SHIM};
        ShimCoverage before = ShimCoverage.of(index(directory.resolve("before"), null), List.of(demanded));
        ShimCoverage after = ShimCoverage.of(index(directory.resolve("after"), DEMANDED_SHIM), List.of(demanded));

        assertEquals("shim.demand classes=1 complete=0 partial=1 absent=0 cov=0.0000 skipped.notShim=0", before.line());
        assertEquals("shim.demand classes=1 complete=1 partial=0 absent=0 cov=1.0000 skipped.notShim=0", after.line());
        assertTrue(after.coversEverythingDemanded(), "同一个类补齐之后，需求面这一格从 0/1 变成 1/1");
        assertFalse(before.coversEverythingDemanded(), "");
        assertEquals(
                before.shimFaceClasses(),
                after.shimFaceClasses(),
                "库存这一格不随覆盖升级跳动——它只作背景，不进比值");
    }

    // ---------------------------------------------------------------- fixtures

    private static HostClassIndex index(Path directory, String declaredComplete) throws IOException {
        Path hostClasses = directory.resolve("host-classes");
        writeClass(hostClasses, "net/minecraft/class_100", "method_1()V");
        Path hostJar = jar(directory.resolve("client.jar"), hostClasses, null);

        Path shimClasses = directory.resolve("shim-classes");
        writeClass(shimClasses, DEMANDED_SHIM.replace('.', '/'), "method_1()V");
        writeClass(shimClasses, DEMANDED_SHIM_SECOND.replace('.', '/'), "method_2()V");
        Path shimJar = jar(
                directory.resolve("unimute-loader.jar"),
                shimClasses,
                declaredComplete == null ? null : declaredComplete + "\n");

        Path tiny = directory.resolve("naming.tiny");
        Files.writeString(
                tiny,
                String.join("\n", "tiny\t2\t0\tofficial\tintermediary", "c\ta\tnet/minecraft/class_100"),
                StandardCharsets.UTF_8);
        Path indexJar = HostIndexJarBuilder.project(
                        hostJar,
                        directory.resolve("index.jar"),
                        HostNameMappings.fromTinyV2("intermediary", tiny),
                        List.of(),
                        null,
                        null,
                        null,
                        null,
                        shimJar)
                .jar();
        return JarInjectionTargetRegistry.fromHostJar(indexJar).index();
    }

    private static Path jar(Path jarFile, Path classesRoot, String declaration) throws IOException {
        try (OutputStream out = Files.newOutputStream(jarFile);
                JarOutputStream jar = new JarOutputStream(out);
                Stream<Path> files = Files.walk(classesRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                jar.putNextEntry(new JarEntry(
                        classesRoot.relativize(file).toString().replace(java.io.File.separatorChar, '/')));
                jar.write(Files.readAllBytes(file));
                jar.closeEntry();
            }
            if (declaration != null) {
                jar.putNextEntry(new JarEntry(HostIndexJarBuilder.SHIM_COMPLETE_ENTRY));
                jar.write(declaration.getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return jarFile;
    }

    static void writeClass(Path root, String internalName, String... methodTexts) throws IOException {
        org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
        writer.visit(
                org.objectweb.asm.Opcodes.V17,
                org.objectweb.asm.Opcodes.ACC_PUBLIC | org.objectweb.asm.Opcodes.ACC_SUPER,
                internalName,
                null,
                "java/lang/Object",
                null);
        for (String text : methodTexts) {
            int paren = text.indexOf('(');
            org.objectweb.asm.MethodVisitor method = writer.visitMethod(
                    org.objectweb.asm.Opcodes.ACC_PUBLIC,
                    text.substring(0, paren),
                    text.substring(paren),
                    null,
                    null);
            method.visitCode();
            method.visitInsn(org.objectweb.asm.Opcodes.RETURN);
            method.visitMaxs(0, 1);
            method.visitEnd();
        }
        writer.visitEnd();
        Path target = root.resolve(internalName + ".class");
        Files.createDirectories(target.getParent());
        Files.write(target, writer.toByteArray());
    }
}
