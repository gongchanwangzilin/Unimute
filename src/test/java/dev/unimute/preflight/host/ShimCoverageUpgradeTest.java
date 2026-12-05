package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.preflight.InjectionTargetRegistry;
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
 * 垫片类的成员覆盖**会升级**：同一个类、同一份字节，只换产出方的那一句声明，{@code PARTIAL} 就变 {@code COMPLETE}。
 *
 * <p>用的是注入表真的点名的那一层（{@code IForgeBlockState} 这类挂到原版类上的
 * {@code IForge*} 补丁接口，41 名、今天解析到 13），不是随手造一个类名。
 *
 * <p>为什么需要这条用例：垫片面按构造不全是常态（{@code ForgeHooksClient} 我们只有 2 个方法、上游数百个），
 * 所以一上来就整片 {@code PARTIAL} 是对的。但垫片面会按类补齐（L5e 正在补 29 个），补完之后
 * 「这个类没有成员 X」就已经是真结论了。没有升级路径，{@code cov(shim)} 永远只有一个值——
 * 那它是个数，不是判据。
 *
 * <p>唯一变量是 loader-dist 里的 {@code META-INF/unimute-shim-complete.tsv}：产出方用它声明
 * 「这个垫片类的成员面已按上游核全」。生成器只照抄，消费方只读，谁都不许自己猜。
 */
class ShimCoverageUpgradeTest {

    private static final String HOST_CLASS = "net.minecraft.class_100";
    private static final String SHIM_CLASS = "net.minecraftforge.common.extensions.IForgeBlockState";
    private static final String SHIM_INTERNAL = "net/minecraftforge/common/extensions/IForgeBlockState";

    @Test
    void declaringTheSurfaceCompleteUpgradesTheSameClassFromPartialToComplete(@TempDir Path directory)
            throws IOException {
        JarInjectionTargetRegistry partial = registry(directory.resolve("before"), null);
        assertEquals(
                HostClassIndex.MemberCoverage.PARTIAL,
                partial.index().memberCoverage(SHIM_CLASS),
                "没有声明时垫片类的成员覆盖一律 PARTIAL：我们的垫片面按构造不全");

        JarInjectionTargetRegistry complete = registry(directory.resolve("after"), SHIM_CLASS);
        assertEquals(
                HostClassIndex.MemberCoverage.COMPLETE,
                complete.index().memberCoverage(SHIM_CLASS),
                "产出方声明成员面已核全之后，同一个类的覆盖要升到 COMPLETE——否则这个刻度永远只有一个值");

        InjectionTargetRegistry.Resolution.Unresolved degraded = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                partial.resolve(SHIM_CLASS, "onAbsentMember()V"),
                "升级前后都不该命中这个不存在的成员");
        assertEquals(
                "MIXIN_TARGET_MEMBER_NOT_PROVEN",
                degraded.refusal().code(),
                "升级前：垫片面没核全，缺的成员只能记我方未证");
        assertInstanceOf(Attribution.LoaderInternal.class, degraded.refusal().attribution(), "升级前归因落我方");
        assertTrue(
                degraded.refusal().detail().contains("member-coverage=PARTIAL"),
                "升级前要能看出「这个类成员表不全」: " + degraded.refusal().detail());

        InjectionTargetRegistry.Resolution.Unresolved attributed = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                complete.resolve(SHIM_CLASS, "onAbsentMember()V"),
                "升级后仍不命中：这个成员确实不在核全的垫片面里");
        assertEquals(
                "MIXIN_TARGET_MEMBER_UNRESOLVED",
                attributed.refusal().code(),
                "升级后：成员面已核全，缺的成员就是真结论，码要回到「模组点了不存在的成员」");
        assertInstanceOf(
                Attribution.SingleModArtifact.class,
                attributed.refusal().attribution(),
                "升级后归因必须落模组——这正是 PARTIAL 存在的理由：升级前不许这么判");
        assertTrue(
                !attributed.refusal().detail().contains("member-coverage="),
                "升级后不再加覆盖注解，免得每一行都被撑长: " + attributed.refusal().detail());
    }

    @Test
    void theDeclarationIsSelfAttestedInTheArtifactAndOnlyShimClassesCanBeUpgraded(@TempDir Path directory)
            throws IOException {
        Path before = indexJar(directory.resolve("before"), null);
        Path after = indexJar(directory.resolve("after"), SHIM_CLASS);

        assertEquals(
                "0",
                HostIndexJarBuilder.verifyProvenance(before).get("source.shim.classes.complete"),
                "没声明时自证行要写 0，不许省掉这一格");
        assertEquals(
                "1",
                HostIndexJarBuilder.verifyProvenance(after).get("source.shim.classes.complete"),
                "声明一个就写 1：这一格是「升级了几个类」的唯一凭据");
        assertEquals(
                java.util.Set.of(SHIM_CLASS),
                HostIndexJarBuilder.verifiedShimClassesOf(after),
                "产物里的已核对名单要能被消费方独立读出");
        assertTrue(
                HostIndexJarBuilder.verifiedShimClassesOf(before).isEmpty(),
                "没有那张表就是空集合：一个都还没核过");

        // 名单里写一个**不在垫片 jar 里**的类（宿主类），生成器必须丢掉它：
        // 照抄一张手写清单就把宿主类标成我们的手写面，同时也就把「字节原文」降级了。
        Path forged = indexJar(directory.resolve("forged"), HOST_CLASS);
        assertEquals(
                "0",
                HostIndexJarBuilder.verifyProvenance(forged).get("source.shim.classes.complete"),
                "声明里点名的类不在垫片 jar 里，就不许进「已核对」那张表");
        assertEquals(
                HostClassIndex.MemberCoverage.PARTIAL,
                JarInjectionTargetRegistry.fromHostJar(forged).index().memberCoverage(SHIM_CLASS),
                "那只垫片类没有声明，仍是 PARTIAL——伪造的那一行不牵连它");
    }

    // ---------------------------------------------------------------- fixtures

    private static JarInjectionTargetRegistry registry(Path directory, String declaredComplete) throws IOException {
        return JarInjectionTargetRegistry.fromHostJar(indexJar(directory, declaredComplete));
    }

    /**
     * @param declaredComplete 写进垫片 jar 的 {@code META-INF/unimute-shim-complete.tsv} 的那一行；
     *                         {@code null} 表示这只 jar 没有那张表（一个垫片类都还没核全）
     */
    private static Path indexJar(Path directory, String declaredComplete) throws IOException {
        Path hostClasses = directory.resolve("host-classes");
        writeClass(hostClasses, "net/minecraft/class_100", "method_1()V");
        Path hostJar = jar(directory.resolve("client.jar"), hostClasses, null);

        Path shimClasses = directory.resolve("shim-classes");
        writeClass(shimClasses, SHIM_INTERNAL, "onSomething()V");
        Path shimJar = jar(
                directory.resolve("unimute-loader.jar"),
                shimClasses,
                declaredComplete == null ? null : declaredComplete + "\n");

        Path tiny = directory.resolve("naming.tiny");
        Files.writeString(
                tiny,
                String.join("\n", "tiny\t2\t0\tofficial\tintermediary", "c\ta\tnet/minecraft/class_100"),
                StandardCharsets.UTF_8);
        return HostIndexJarBuilder.project(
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
    }

    /** @param declaration {@link HostIndexJarBuilder#SHIM_COMPLETE_ENTRY} 的内容；{@code null} 表示不写这张表 */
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
