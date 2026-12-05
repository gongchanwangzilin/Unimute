package dev.unimute.preflight.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.Attribution;
import dev.unimute.preflight.InjectionTargetRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 索引的**来源维度**：一个类的成员表全不全，由它从哪儿来决定。
 *
 * <p>实测形态（L2c 取证）：8 个垫片类、54 条 mixin 点名在索引里查不到，索引自证写着
 * {@code coverage=HOST_INCOMPLETE libs=68 source=client-jar+libraries}——垫片 jar 不在来源里。
 * 把垫片并进来是必要的（类在场要答对），但**不许**把它的成员覆盖当成完整：{@code ForgeHooksClient}
 * 我们只有 2 个方法、上游数百个。所以分轴：
 *
 * <ul>
 *   <li><b>类在场</b>：垫片类是我们在场的证据，{@code CLASS_UNRESOLVED} 对它不该出现；</li>
 *   <li><b>成员覆盖</b>：宿主 jar / 库 = {@code COMPLETE}（可以判「成员不存在」），
 *       垫片 jar = {@code PARTIAL}（只能记我方未证），没有任何来源 = {@code ABSENT}。</li>
 * </ul>
 */
class IndexSourceDimensionTest {

    private static final String HOST_CLASS = "net.minecraft.class_100";
    private static final String SHIM_CLASS = "net.minecraftforge.common.ForgeHooksClient";

    @Test
    void shimClassIsPresentButItsMemberCoverageIsPartial(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithShim(directory);

        assertTrue(
                registry.index().facts(SHIM_CLASS).isPresent(),
                "垫片类必须在我们索引里：它确实是我们发得出去的字节，「类不存在」对它不成立");
        assertEquals(
                HostClassIndex.MemberCoverage.PARTIAL,
                registry.index().memberCoverage(SHIM_CLASS),
                "垫片类的成员表按构造不全：成员覆盖只能是 PARTIAL");

        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(SHIM_CLASS, "onAbsentMember()V"),
                "垫片类没有这个成员，不许当命中");

        assertEquals(
                "MIXIN_TARGET_MEMBER_NOT_PROVEN",
                unresolved.refusal().code(),
                "垫片类的成员缺失只能记我方未证：把我们的垫片面缺口判成模组缺陷，玩家会去找模组作者");
        assertInstanceOf(
                Attribution.LoaderInternal.class,
                unresolved.refusal().attribution(),
                "降级之后归因必须落在我方");
        assertTrue(
                unresolved.refusal().detail().contains("degraded-from=MIXIN_TARGET_MEMBER_UNRESOLVED"),
                "降级必须留痕: " + unresolved.refusal().detail());
        assertTrue(
                unresolved.refusal().detail().contains("member-coverage=PARTIAL"),
                "行里要能看出「这个类的成员表不全」: " + unresolved.refusal().detail());
        assertTrue(
                unresolved.refusal().detail().contains("source=shim"),
                "行里要能看出这个类来自垫片 jar: " + unresolved.refusal().detail());
    }

    @Test
    void hostClassMemberCoverageStaysCompleteAndKeepsTheModDefect(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithShim(directory);

        assertEquals(
                HostClassIndex.MemberCoverage.COMPLETE,
                registry.index().memberCoverage(HOST_CLASS),
                "宿主 jar 里的类，成员表就是字节里的全部成员");

        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(HOST_CLASS, "method_999()V"),
                "宿主类没有这个成员，不许当命中");

        assertEquals(
                "MIXIN_TARGET_MEMBER_UNRESOLVED",
                unresolved.refusal().code(),
                "成员覆盖完整时，成员不存在归模组——这一档不许被来源维度顺手改掉");
        assertInstanceOf(
                Attribution.SingleModArtifact.class,
                unresolved.refusal().attribution(),
                "归因必须落模组");
        assertTrue(
                !unresolved.refusal().detail().contains("member-coverage="),
                "成员覆盖完整时不加这一段，免得每一行都被撑长: " + unresolved.refusal().detail());
    }

    @Test
    void classWithNoSourceIsAbsentAndItsCoverageIsNotComplete(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registryWithShim(directory);

        assertEquals(
                HostClassIndex.MemberCoverage.ABSENT,
                registry.index().memberCoverage("net.minecraft.class_404"),
                "哪个源都没有这个类：成员覆盖是 ABSENT，不是「完整且没有成员」");

        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve("net.minecraft.class_404", "method_1()V"));

        assertEquals(
                "MIXIN_TARGET_CLASS_UNRESOLVED",
                unresolved.refusal().code(),
                "类级否定由本类如实答「索引里没有它」，归因由消费方按 classCoverage 决定（见 MixinRequiredTargetAttributionTest）");
        assertEquals(
                InjectionTargetRegistry.ClassCoverage.INCOMPLETE,
                registry.classCoverage("net.minecraft.class_404"),
                "这份索引只来自索引 jar（没有库清单与制品表）：覆盖不完整，消费方必须把它降级成我方未证");
    }

    @Test
    void indexJarDeclaresItsFormatAndShimClassesSoARebuildCannotSilentlyLoseThem(@TempDir Path directory)
            throws IOException {
        JarInjectionTargetRegistry registry = registryWithShim(directory);
        assertTrue(registry.index().facts(SHIM_CLASS).isPresent(), "夹具前提：垫片类已在索引里");
        assertEquals(
                HostIndexJarBuilder.INDEX_FORMAT,
                HostIndexJarBuilder.verifyProvenance(indexJarOf(directory)).get("format"),
                "产物必须自证格式版本；消费方读到别的版本要带码拒，不许按老格式硬读");
    }

    // ---------------------------------------------------------------- fixtures

    /** 一个宿主 jar + 一个垫片 jar 产的索引 jar，再按**产品的读法**建注册表。 */
    private static JarInjectionTargetRegistry registryWithShim(Path directory) throws IOException {
        Path indexJar = indexJarOf(directory);
        return JarInjectionTargetRegistry.fromHostJar(indexJar);
    }

    private static Path indexJarOf(Path directory) throws IOException {
        Path hostClasses = directory.resolve("host-classes");
        HostIndexNamespaceAliasTest.writeClass(hostClasses, "net/minecraft/class_100", "method_1()V");
        Path hostJar = jar(directory.resolve("client.jar"), hostClasses);

        Path shimClasses = directory.resolve("shim-classes");
        HostIndexNamespaceAliasTest.writeClass(shimClasses, SHIM_CLASS.replace('.', '/'), "onSomething()V");
        Path shimJar = jar(directory.resolve("unimute-loader.jar"), shimClasses);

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

    private static Path jar(Path jarFile, Path classesRoot) throws IOException {
        try (java.io.OutputStream out = Files.newOutputStream(jarFile);
                java.util.jar.JarOutputStream jar = new java.util.jar.JarOutputStream(out);
                java.util.stream.Stream<Path> files = Files.walk(classesRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                jar.putNextEntry(new java.util.jar.JarEntry(
                        classesRoot.relativize(file).toString().replace(java.io.File.separatorChar, '/')));
                jar.write(Files.readAllBytes(file));
                jar.closeEntry();
            }
        }
        return jarFile;
    }
}
