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
 * 描述符的比较必须发生在换算之后：{@code Item$Properties} 与 {@code class_1792$class_1793} 是同一个类型。
 *
 * <p>真实证据（UNIM-112 喂表后实测）：{@code namespace-fed=45/45} 之后 {@code MIXIN_TARGET_NAME_NOT_PROJECTED}
 * 1634→2，却冒出 20 条 {@code MIXIN_TARGET_SIGNATURE_MISMATCH}（architectury 3 / create 4 / modernfix 7 /
 * oculus 6，改前 0），四件带缺口件变成整件被拒。拒绝原文形如
 * 「宿主类 {@code net.minecraft.class_1792} 声明了 {@code <init>(Lnet/minecraft/class_1792$class_1793;)V}，
 * 与目标 {@code <init>(Lnet/minecraft/world/item/Item$Properties;)V} 描述符不一致」——两套名字，同一个类型。
 *
 * <p>两档判据写死在这里，而且必须成对：①同一个类型的两种写法要命中（不许出 mismatch）；
 * ②描述符里确实是另一个类型时才是 {@code SIGNATURE_MISMATCH}，归因模组。只有一条等于没验另一个方向。
 *
 * <p>夹具走产品的形态：索引键是 intermediary、mojmap 名靠**索引自己的别名表**回答（{@code fromHostJar}
 * 那条路没有投影对象，这正是事故现场），别名走 {@link HostTypeAliases#ofMojmapTsv(Path)} 同一份读方。
 */
class HostNamespaceDescriptorComparisonTest {

    private static final String HOST_CLASS = "net.minecraft.class_1792";
    private static final String PROPERTIES_INTERMEDIARY = "net.minecraft.class_1792$class_1793";
    private static final String PROPERTIES_MOJMAP = "net.minecraft.world.item.Item$Properties";

    @Test
    void theSameTypeUnderTwoNamesIsAHitAndNeverAMismatch(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = registry(directory, "net/minecraft/class_1792$class_1793");

        InjectionTargetRegistry.Resolution.Resolved resolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Resolved.class,
                registry.resolve(HOST_CLASS, "<init>(L" + PROPERTIES_MOJMAP.replace('.', '/') + ";)V"),
                "宿主声明的是 class_1792$class_1793、目标写的是 Item$Properties：同一个类型的两种写法，必须命中");

        assertEquals(
                "<init>(Lnet/minecraft/class_1792$class_1793;)V",
                resolved.member(),
                "解析结果必须给出宿主自己的写法，而不是把目标的原文当答案");
    }

    @Test
    void aGenuinelyDifferentDescriptorTypeStaysAModDefect(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry =
                registry(directory, "net/minecraft/class_1792$class_1793");

        // 宿主声明的是 class_1799；目标写的是 class_1795。两者都在索引里、都投得过去，
        // 所以这个不一致是**换算完成之后**的不一致——那正是模组写错了签名。
        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(HOST_CLASS, "<init>(Lnet/minecraft/class_1795;)V"),
                "宿主没有这个构造器，不许当命中");

        assertEquals(
                "MIXIN_TARGET_SIGNATURE_MISMATCH",
                unresolved.refusal().code(),
                "换算成功之后仍对不上，才是模组缺陷");
        assertInstanceOf(
                Attribution.SingleModArtifact.class,
                unresolved.refusal().attribution(),
                "这一档必须归因模组；归成我方债会让真正写错的模组永远不派活");
    }

    /**
     * 同一棵类树 + 一张别名表：索引键是 intermediary，mojmap 名由别名回答。
     *
     * @param properties the canonical (intermediary) name of the nested type the host constructor takes
     */
    private static JarInjectionTargetRegistry registry(Path directory, String properties) throws IOException {
        Path classes = directory.resolve("classes");
        String propertiesInternal = properties.replace('.', '/');
        HostIndexNamespaceAliasTest.writeClass(classes, propertiesInternal);
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1795");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1799");
        HostIndexNamespaceAliasTest.writeClass(
                classes, "net/minecraft/class_1792", "<init>(L" + propertiesInternal + ";)V");

        Path aliases = directory.resolve("type-alias.tsv");
        Files.writeString(
                aliases,
                String.join("\n",
                        PROPERTIES_MOJMAP + "\t" + properties,
                        "net.minecraft.world.item.Item\t" + HOST_CLASS),
                StandardCharsets.UTF_8);

        HostClassIndex index = HostClassIndex.ofClassesDirectory(classes)
                .answeringWithAudit(HostTypeAliases.ofMojmapTsv(aliases))
                .index();
        assertTrue(
                index.facts(PROPERTIES_MOJMAP).isPresent(),
                "夹具前提：mojmap 名必须由别名答到——事故现场就是「类名找得到、描述符没翻」");
        JarInjectionTargetRegistry registry = new JarInjectionTargetRegistry(index);
        assertTrue(
                !registry.hasProjection(),
                "夹具前提：这条路没有投影对象（fromHostJar 那条产物路径），换名只能靠索引自己的别名");
        return registry;
    }

    /**
     * 归因门槛：索引自己说「库清单没取到」时，签名不一致**不许**记模组（§9.3）。
     *
     * <p>实测那条误归因的归因行末尾写着 {@code coverage=INCOMPLETE libs=?}——判据自己在日志里承认没看全，
     * 却仍然出了 {@code MOD_DEFECT}。两档在数据里必须是两个值：这一条钉住降级后的码与它的留痕。
     */
    @Test
    void incompleteCoverageDowngradesTheBlameInsteadOfNamingTheMod(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = incompleteCoverageRegistry(directory);

        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(HOST_CLASS, "<init>(Lnet/minecraft/class_1795;)V"),
                "宿主没有这个构造器，不许当命中");

        assertEquals(
                "MIXIN_TARGET_SIGNATURE_NOT_PROVEN",
                unresolved.refusal().code(),
                "coverage=INCOMPLETE 时不许出 SIGNATURE_MISMATCH：看没全的时候这个「不一致」不成立");
        assertInstanceOf(
                Attribution.LoaderInternal.class,
                unresolved.refusal().attribution(),
                "降级之后归因必须落在我方，而不是换了码还记在模组头上");
        assertTrue(
                unresolved.refusal().detail().contains("degraded-from=MIXIN_TARGET_SIGNATURE_MISMATCH"),
                "降级必须留痕，否则条数凭空挪到我们这一栏: " + unresolved.refusal().detail());
        assertTrue(
                unresolved.refusal().detail().contains("view=INCOMPLETE"),
                "行里要保留覆盖度原值: " + unresolved.refusal().detail());
        assertTrue(
                unresolved.refusal().detail().contains("libs=absent"),
                "行里要保留库条数原值（没取到就是 absent，不是 0）: " + unresolved.refusal().detail());
    }

    /**
     * 归因门槛的另一半：覆盖完整时，同一个形态必须仍是 `SIGNATURE_MISMATCH` + 归模组。
     *
     * <p>只有降级那一支有用例、正例只活在探针里，等于这条码在 CI 上没有产出点——「登记了却没产出点」
     * 是本项目清过三次的账。这一条把正例钉进 CI：索引完整（客户端 jar + 已解析库清单 + 制品表 + 指纹）。
     */
    @Test
    void completeCoverageKeepsTheMismatchAsAModDefect(@TempDir Path directory) throws IOException {
        JarInjectionTargetRegistry registry = completeCoverageRegistry(directory);

        assertEquals(
                InjectionTargetRegistry.ClassCoverage.COMPLETE,
                registry.classCoverage(HOST_CLASS),
                "夹具前提：这一条要验的是覆盖完整的那一半，覆盖不完整就验不到它");

        InjectionTargetRegistry.Resolution.Unresolved unresolved = assertInstanceOf(
                InjectionTargetRegistry.Resolution.Unresolved.class,
                registry.resolve(HOST_CLASS, "<init>(Lnet/minecraft/class_1795;)V"),
                "宿主没有这个构造器，不许当命中");

        assertEquals(
                "MIXIN_TARGET_SIGNATURE_MISMATCH",
                unresolved.refusal().code(),
                "覆盖完整时同一个形态必须是模组缺陷，不许被降级口径吞掉");
        assertInstanceOf(
                Attribution.SingleModArtifact.class,
                unresolved.refusal().attribution(),
                "覆盖完整时归因必须落模组");
    }

    /** 覆盖完整的注册表：客户端 jar + 已解析库清单（零条）+ 制品表 + 指纹，四样齐才算 COMPLETE。 */
    private static JarInjectionTargetRegistry completeCoverageRegistry(Path directory) throws IOException {
        Path classes = directory.resolve("complete-classes");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1795");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1799");
        HostIndexNamespaceAliasTest.writeClass(
                classes, "net/minecraft/class_1792", "<init>(Lnet/minecraft/class_1799;)V");
        Path hostJar = jar(directory.resolve("complete-host.jar"), classes);
        Path artifactClasses = directory.resolve("complete-artifacts");
        HostIndexNamespaceAliasTest.writeClass(artifactClasses, "com/example/Probe");
        Path artifactJar = jar(directory.resolve("complete-artifact.jar"), artifactClasses);
        Path tiny = directory.resolve("complete-naming.tiny");
        Files.writeString(
                tiny,
                String.join("\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\ta\tnet/minecraft/class_1792",
                        "c\tb\tnet/minecraft/class_1795",
                        "c\tc\tnet/minecraft/class_1799"),
                StandardCharsets.UTF_8);
        return JarInjectionTargetRegistry.fromClientSources(
                        List.of(HostClassIndex.IndexSource.host(hostJar)),
                        HostNameMappings.fromTinyV2("intermediary", tiny),
                        null,
                        new JarInjectionTargetRegistry.LibraryInventory(0, 0))
                .withArtifactClasses(HostClassIndex.ofArtifacts(List.of(
                                HostClassIndex.IndexSource.artifact("probe-artifact.jar", artifactJar)))
                        .index());
    }

    /**
     * 覆盖度 INCOMPLETE 的注册表：只给客户端 jar、没给库清单，与 `libs=?` 那一行是同一种形态。
     */
    private static JarInjectionTargetRegistry incompleteCoverageRegistry(Path directory) throws IOException {
        Path classes = directory.resolve("incomplete-classes");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1795");
        HostIndexNamespaceAliasTest.writeClass(classes, "net/minecraft/class_1799");
        HostIndexNamespaceAliasTest.writeClass(
                classes, "net/minecraft/class_1792", "<init>(Lnet/minecraft/class_1799;)V");
        Path hostJar = jar(directory.resolve("host.jar"), classes);
        Path tiny = directory.resolve("naming.tiny");
        Files.writeString(
                tiny,
                String.join("\n",
                        "tiny\t2\t0\tofficial\tintermediary",
                        "c\ta\tnet/minecraft/class_1792",
                        "c\tb\tnet/minecraft/class_1795",
                        "c\tc\tnet/minecraft/class_1799"),
                StandardCharsets.UTF_8);
        return JarInjectionTargetRegistry.fromClientSources(
                List.of(HostClassIndex.IndexSource.host(hostJar)),
                HostNameMappings.fromTinyV2("intermediary", tiny),
                null);
    }

    /** 把一个类目录打成 jar：索引源只认 jar（`IndexSource.host` 的契约）。 */
    private static Path jar(Path jarFile, Path classesRoot) throws IOException {
        try (OutputStream out = Files.newOutputStream(jarFile);
                JarOutputStream jar = new JarOutputStream(out);
                Stream<Path> files = Files.walk(classesRoot)) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList()) {
                jar.putNextEntry(new JarEntry(classesRoot.relativize(file).toString().replace('\\', '/')));
                jar.write(Files.readAllBytes(file));
                jar.closeEntry();
            }
        }
        return jarFile;
    }

    /** 别名表的行数要能对得上，否则上面两条用例验的是「表没读到」而不是判据。 */
    @Test
    void fixtureAliasTableIsReadByTheSameReaderAsProduction(@TempDir Path directory) throws IOException {
        Path aliases = directory.resolve("type-alias.tsv");
        Files.writeString(
                aliases,
                String.join("\n", PROPERTIES_MOJMAP + "\t" + PROPERTIES_INTERMEDIARY),
                StandardCharsets.UTF_8);
        HostTypeAliases read = HostTypeAliases.ofMojmapTsv(aliases);
        assertEquals(
                List.of(PROPERTIES_MOJMAP),
                List.copyOf(read.mojmap().keySet()),
                "别名表读方要把这一行读进来，不然上面的「找不到类型」是夹具的错");
        assertEquals(PROPERTIES_INTERMEDIARY, read.mojmap().get(PROPERTIES_MOJMAP));
    }
}
