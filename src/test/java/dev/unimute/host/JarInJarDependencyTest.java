package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.LoadRefusal;
import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * jar-in-jar 里带的模组必须进装载集，否则「声明了对它的依赖」会被判成缺依赖——那是**误杀**。
 *
 * <p>为什么这条必须有：{@code NestedModules.collect} 建好了却没有任何调用点，于是 create 这类把
 * {@code flywheel}/{@code ponder} 放进 {@code META-INF/jarjar/} 的制品，在依赖判定眼里根本没带那两个模组，
 * 报出来的却是一条指着模组的 {@code DEPENDENCY_MISSING}。
 *
 * <p>两条一起验，缺一条就只是单向判据：**并进来的**（嵌套模块进了装载集，依赖被满足）与
 * **真缺仍然拒**（嵌套里没有那个 id → 拒，理由点名它）。
 */
class JarInJarDependencyTest {

    @Test
    void aNestedModuleSatisfiesTheOuterModsDependency(@TempDir Path directory) throws IOException {
        Path outer = outerJarWithNested(directory, "innerlib", "[1,)");

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(outer)));

        LoaderPipeline.Stage.Converted converted = assertInstanceOf(
                LoaderPipeline.Stage.Converted.class, stage,
                "带 META-INF/jarjar 的制品必须转换成功，且嵌套模块要并进装载集: " + stage);
        List<String> ids = converted.mods().stream().map(mod -> mod.mod().id()).toList();
        assertTrue(ids.contains("outer"), "外层模组必须在装载集里: " + ids);
        assertTrue(ids.contains("innerlib"),
                "jar-in-jar 里的模块必须并进装载集，否则依赖判定看不见它: " + ids);
    }

    @Test
    void aDependencyMissingFromTheNestedJarsIsStillRefused(@TempDir Path directory) throws IOException {
        Path outer = outerJarWithNested(directory, "absentmod", "[1,)");

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(
                LoaderPipeline.ordered(List.of(outer)),
                (targetClass, member) -> new InjectionTargetRegistry.Resolution.Resolved(
                        targetClass, member, targetClass));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(LoaderPipeline.Verdict.Refused.class, verdict,
                "嵌套里没有那个模组时仍要拒——真缺不许被这次的合并顺手放过: " + verdict);
        List<LoadRefusal> missing = refused.refusals().stream()
                .filter(refusal -> refusal.detail().contains("absentmod"))
                .toList();
        assertTrue(!missing.isEmpty(), "理由必须点名缺的是哪个 modId: " + refused.refusals());
    }

    /** 外层 NeoForge 制品：`mods.toml` 声明对 `dependsOn` 的必需依赖，jarjar 里放一个真实的内嵌模组。 */
    private static Path outerJarWithNested(Path directory, String dependsOn, String range) throws IOException {
        Path nestedDir = Files.createDirectories(directory.resolve("nested"));
        Path innerJar = ModJarBuilder.neoForge("innerlib-1.0.0.jar", """
                modLoader="javafml"
                loaderVersion="[47,)"
                license="MIT"
                [[mods]]
                modId="innerlib"
                version="1.0.0"
                displayName="Inner Lib"
                """)
                .modClass("com.example.lib.LibMod", "innerlib", true)
                .write(nestedDir);
        byte[] innerBytes = Files.readAllBytes(innerJar);

        Path outerDir = Files.createDirectories(directory.resolve("outer"));
        Path outerWithoutNested = ModJarBuilder.neoForge("outer.jar", """
                modLoader="javafml"
                loaderVersion="[47,)"
                license="MIT"
                [[mods]]
                modId="outer"
                version="1.0.0"
                displayName="Outer"
                [[dependencies.outer]]
                modId="%s"
                mandatory=true
                versionRange="%s"
                ordering="NONE"
                side="BOTH"
                """.formatted(dependsOn, range))
                .modClass("com.example.outer.OuterMod", "outer", true)
                .write(outerDir);

        return withExtraEntry(outerWithoutNested, "META-INF/jarjar/innerlib-1.0.0.jar", innerBytes,
                outerDir.resolve("outer-with-nested.jar"));
    }

    /** 把一个二进制条目加进已建好的 jar：测试夹具侧的小工具，产品里没有对应能力也不需要。 */
    private static Path withExtraEntry(Path jar, String entryName, byte[] bytes, Path target) throws IOException {
        List<Map.Entry<String, byte[]>> entries = new ArrayList<>();
        try (InputStream raw = Files.newInputStream(jar); ZipInputStream in = new ZipInputStream(raw)) {
            ZipEntry entry = in.getNextEntry();
            while (entry != null) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                in.transferTo(buffer);
                entries.add(Map.entry(entry.getName(), buffer.toByteArray()));
                in.closeEntry();
                entry = in.getNextEntry();
            }
        }
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(target))) {
            for (Map.Entry<String, byte[]> item : entries) {
                out.putNextEntry(new ZipEntry(item.getKey()));
                out.write(item.getValue());
                out.closeEntry();
            }
            out.putNextEntry(new ZipEntry(entryName));
            out.write(bytes);
            out.closeEntry();
        }
        return target;
    }
}
