package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.failure.Refusals;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 「同一个 mod id 出现两次」要分三种形态，两两不许互相折：
 *
 * <table>
 *   <caption>三种形态与结局</caption>
 *   <tr><th>形态</th><th>结局</th><th>为什么</th></tr>
 *   <tr><td>两件顶层制品声明同一 id</td><td>带码拒绝 {@code MOD_ID_DUPLICATE}</td>
 *       <td>重复模组：主流加载器也一样崩在 id 重名上，玩家必须自己移走一件</td></tr>
 *   <tr><td>同一件制品的两层声明同一 id</td><td>带码拒绝 {@code MOD_ID_DECLARED_TWICE}</td>
 *       <td>那一件自己的元数据把同一个名字写了两遍，同样是重复模组；码不同是因为归因不同
 *       （{@code MOD_DEFECT}，不是两件制品撞车）</td></tr>
 *   <tr><td>两件父制品各带一份同一个库（{@code META-INF/jars/}）</td><td>继续加载</td>
 *       <td>{@code NESTED_LIBRARY_UNISOLATED} 隔离缺口（我方债），不是冲突</td></tr>
 * </table>
 *
 * <p>为什么必须有这张表的用例：{@link LoadOrder} 与计划期出口守卫原先把三种形态一律当成
 * 「唯一性没做完」抛出去（第三种合法输入因此崩成 {@code [INTERNAL_DEFECT]}）。把判据从「按 id」放宽成
 * 「按单元」时，前两种**一条都不许跟着松掉**——那会把已知的模组侧问题变成我们的漏判。
 */
class ModIdDuplicateVersusBundledLibraryTest {

    private static final String SHARED_ID = "sharedlib";

    /** 形态一：两件顶层制品声明同一 id → 带码拒绝（不是异常，也不是放行）。 */
    @Test
    void twoTopLevelArtifactsWithTheSameModIdAreStillRefused(@TempDir Path directory) throws IOException {
        Path alpha = jar(directory, "alpha.jar", "twins", Map.of());
        Path beta = jar(directory, "beta.jar", "twins", Map.of());

        LoaderPipeline.Stage stage = new LoaderPipeline().convert(LoaderPipeline.ordered(List.of(alpha, beta)));

        LoaderPipeline.Stage.Refused refused = assertInstanceOf(LoaderPipeline.Stage.Refused.class, stage,
                "两件制品声明同一个 id 必须带码拒绝，不许放行后让运行期去撞: " + stage);
        assertEquals(Refusals.MOD_ID_DUPLICATE, refused.refusals().get(0).code(), refused.refusals().toString());
        assertTrue(refused.refusals().get(0).detail().contains("alpha.jar")
                        && refused.refusals().get(0).detail().contains("beta.jar"),
                "拒绝理由要点名两件制品: " + refused.refusals().get(0).detail());
    }

    /** 形态二：同一件制品里两层声明同一 id → 同样带码拒绝（那是它自己的元数据写了两遍）。 */
    @Test
    void oneArtifactDeclaringTheSameModIdTwiceIsStillRefused(@TempDir Path directory) throws IOException {
        Map<String, byte[]> entries = entries("parent", "com.example.other.OtherMod");
        entries.put("META-INF/jars/" + SHARED_ID + "-a.jar", nestedLibrary(directory, "a"));
        entries.put("META-INF/jars/" + SHARED_ID + "-b.jar", nestedLibrary(directory, "b"));
        Path parent = ModJarBuilder.write(directory.resolve("parent"), "parent.jar", entries);

        LoaderPipeline.Stage stage = new LoaderPipeline().convert(LoaderPipeline.ordered(List.of(parent)));

        LoaderPipeline.Stage.Refused refused = assertInstanceOf(LoaderPipeline.Stage.Refused.class, stage,
                "同一件制品里同一个 id 声明两遍必须带码拒绝: " + stage);
        assertEquals(Refusals.MOD_ID_DECLARED_TWICE, refused.refusals().get(0).code(),
                "同一制品内部重名走「自己的元数据写了两遍」那一档（MOD_DEFECT），不是两件制品撞车: "
                        + refused.refusals());
        assertTrue(refused.refusals().get(0).detail().contains("parent.jar"),
                "要点名是哪一件制品: " + refused.refusals().get(0).detail());
    }

    /** 形态三：两件父制品各带一份同一个库 → 继续加载，两件单元各自留在装载集合里。 */
    @Test
    void theSameLibraryBundledByTwoParentsKeepsLoading(@TempDir Path directory) throws IOException {
        Map<String, byte[]> alpha = entries("alpha", "com.example.other.OtherMod");
        alpha.put("META-INF/jars/" + SHARED_ID + ".jar", nestedLibrary(directory, "alpha"));
        Map<String, byte[]> beta = entries("beta", "com.example.other.OtherMod");
        beta.put("META-INF/jars/" + SHARED_ID + ".jar", nestedLibrary(directory, "beta"));
        List<Path> jars = List.of(
                ModJarBuilder.write(directory.resolve("alpha"), "alpha.jar", alpha),
                ModJarBuilder.write(directory.resolve("beta"), "beta.jar", beta));

        LoaderPipeline.Stage stage = new LoaderPipeline().convert(LoaderPipeline.ordered(jars));

        LoaderPipeline.Stage.Converted converted = assertInstanceOf(LoaderPipeline.Stage.Converted.class, stage,
                "跨父同名库是隔离缺口，不是冲突，不许拒: " + stage);
        assertEquals(2, converted.mods().stream().filter(mod -> mod.mod().id().equals(SHARED_ID)).count(),
                "两份都要进装载集合（否则等于我们替玩家丢了一份）: " + ids(converted.mods()));
        LoadOrder.Plan plan = LoaderPipeline.ordered(
                converted.mods(), DependencyGraph.evaluate(converted.mods()), evidence());
        assertEquals(converted.mods().size(), plan.mods().size(), "排序同样不许丢掉任何一件: " + ids(plan.mods()));
    }

    private static List<String> ids(List<UmIr.Mod> mods) {
        return mods.stream().map(mod -> mod.mod().id() + "@" + mod.artifact().fileName()).toList();
    }

    private static Map<String, byte[]> entries(String modId, String entrypoint) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8("""
                {"schemaVersion":1,"id":"%s","version":"1.0.0","entrypoints":{"main":["%s"]}}
                """.formatted(modId, entrypoint)));
        entries.put(entrypoint.replace('.', '/') + ".class", ModJarBuilder.classBytes(entrypoint));
        return entries;
    }

    private static Path jar(
            Path directory, String fileName, String modId, Map<String, byte[]> extra) throws IOException {
        Map<String, byte[]> entries = entries(modId, "com.example.other.OtherMod");
        entries.putAll(extra);
        return ModJarBuilder.write(directory, fileName, entries);
    }

    /** 内层库：同一 id、同一版本、同一套类字节；`tag` 只用来让不同副本的文件名不撞。 */
    private static byte[] nestedLibrary(Path directory, String tag) throws IOException {
        Map<String, byte[]> entries = entries(SHARED_ID, "com.example.mod.ExampleMod");
        Path jar = ModJarBuilder.write(directory.resolve("nested-" + tag), SHARED_ID + "-" + tag + ".jar", entries);
        return Files.readAllBytes(jar);
    }

    private static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static LoadOrder.Evidence evidence() {
        return new LoadOrder.Evidence() {
            @Override
            public LoadOrder.Owner ownerOf(String targetClass, String ownArtifact) {
                return LoadOrder.Owner.UNKNOWN;
            }

            @Override
            public LoadOrder.Signal registersIntoVanillaRegistry(String artifact) {
                return LoadOrder.Signal.ABSENT;
            }

            @Override
            public LoadOrder.Signal overridesVanillaData(String artifact) {
                return LoadOrder.Signal.ABSENT;
            }
        };
    }
}
