package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.depend.DependencyGraph;
import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 同一个 mod id 落在多件单元上时装载顺序仍然给得出：排序不吃「id 唯一」这条不成立的假设。
 *
 * <p>真实形态：{@code iris-1.7.6} 与 {@code sodium-fabric-0.5.13} 各自把
 * {@code fabric-api-base-0.4.31} 打进 {@code META-INF/jars/}，两件一起装时那个库 id 就落在两件单元上。
 * 那是 {@code NESTED_LIBRARY_UNISOLATED} 隔离缺口（我方债，默认继续加载），不是冲突——真冲突（同一作用域内
 * 重名）由转换期的 {@code duplicateModId} 以 {@code MOD_ID_DUPLICATE} 拒绝。此前 {@link LoadOrder#order}
 * 按 id 收进 {@link java.util.TreeMap} 并对第二件抛 {@link IllegalStateException}，于是「两件模组一起装」
 * 直接从 {@code load-order} 崩成 {@code [INTERNAL_DEFECT]}（exit 3）。
 *
 * <p>用例成对：反例是那个会崩的输入（两父各带一份同 id 库）必须排得出顺序而不是抛异常；正例是无环的两件
 * 仍然按依赖先后返回，同 id 的库仍然排在依赖它的那件之前。
 */
class LoadOrderDuplicateIdTest {

    private static final String SHARED_ID = "sharedlib";

    /**
     * 反例（原崩溃形态）：两个父制品各带一份同 id 的嵌套库，转换之后那个 id 有两件单元。
     *
     * <p>断言三件事：两件都在计划里（不是悄悄挑一件）、留一行点名 id 与两份来源（不是静默处理）、
     * 同一输入两次给同一顺序。
     */
    @Test
    void aLibraryBundledByTwoParentsIsOrderedInsteadOfCrashing(@TempDir Path directory) throws IOException {
        List<UmIr.Mod> mods = convertedMods(List.of(
                parentBundlingLibrary(directory, "alpha.jar", "alpha"),
                parentBundlingLibrary(directory, "beta.jar", "beta")));
        assertEquals(2, countId(mods, SHARED_ID),
                "这个输入形态的前提是同一个库 id 落在两件单元上: " + ids(mods));

        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(mods);
        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, verdict, evidence());
        LoadOrder.Plan again = LoaderPipeline.ordered(mods, verdict, evidence());

        assertEquals(mods.size(), plan.mods().size(), "排序不能把同 id 的两件并成一件: " + ids(plan.mods()));
        assertEquals(2, countId(plan.mods(), SHARED_ID), "两件同 id 单元都要有自己的位置: " + ids(plan.mods()));
        assertEquals(ids(plan.mods()), ids(again.mods()), "同一输入两次必须给出同一顺序");
        assertTrue(plan.notes().stream().anyMatch(line -> line.contains(SHARED_ID)
                        && line.contains("alpha.jar") && line.contains("beta.jar")),
                "同 id 落多件单元必须留一行、点名两份来源: " + plan.notes());
    }

    /**
     * 正例：无环的两件（库 + 依赖它的模组）仍然按「依赖早于依赖方」返回，同 id 的库两件都排在前面。
     */
    @Test
    void aCycleFreePairStillComesBackInOrder(@TempDir Path directory) throws IOException {
        List<UmIr.Mod> mods = convertedMods(List.of(
                parentBundlingLibrary(directory, "alpha.jar", "alpha"),
                parentBundlingLibrary(directory, "beta.jar", "beta")));

        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, DependencyGraph.evaluate(mods), evidence());

        assertEquals(LoadOrder.Tier.DEPENDENCY, plan.tierOf("alpha.jar!/META-INF/jars/" + SHARED_ID + ".jar"),
                "被必需依赖引用 = 第 2 档: " + plan.report());
        assertEquals(LoadOrder.Tier.ADDON, plan.tierOf("alpha.jar"), "自己必需依赖别人 = 第 4 档: " + plan.report());
        List<String> order = ids(plan.mods());
        assertTrue(order.indexOf(SHARED_ID + "@beta") < order.indexOf("alpha@alpha"),
                "库里两件都必须排在依赖它的制品之前: " + order);
        assertTrue(order.indexOf(SHARED_ID + "@alpha") < order.indexOf("beta@beta"),
                "库里两件都必须排在依赖它的制品之前: " + order);
        assertTrue(plan.notes().stream().noneMatch(line -> line.contains("依赖环")),
                "无环输入不该留下依赖环那一行: " + plan.notes());
    }

    /** 自引用（{@code from == to}）不构成环：它被判据直接跳过，单元留在普通档。 */
    @Test
    void aSelfReferencingEdgeIsSkippedInsteadOfBecomingACycle() {
        UmIr.Mod solo = mod("solo", required("solo"));
        List<UmIr.Mod> mods = List.of(solo);
        DependencyGraph.Verdict verdict = DependencyGraph.evaluate(mods);

        LoadOrder.Plan plan = LoaderPipeline.ordered(mods, verdict, evidence());

        assertEquals(LoadOrder.Tier.ORDINARY, plan.tierOf("solo.jar"),
                "自己依赖自己既不构成第 2 档也不构成第 4 档: " + plan.report());
        assertTrue(plan.notes().stream().noneMatch(line -> line.contains("依赖环")),
                "自引用不是环，不该留依赖环那一行: " + plan.notes());
    }

    /** 空输入是合法输入（零个模组的启动）：空计划，不抛异常、不造假行。 */
    @Test
    void anEmptyInputGivesAnEmptyPlan() {
        LoadOrder.Plan plan = LoadOrder.order(List.of(), List.of(), evidence());

        assertTrue(plan.mods().isEmpty(), "零件制品就该给出空顺序: " + plan.mods());
        assertTrue(plan.placements().isEmpty(), "没有制品就没有判据行: " + plan.report());
        assertTrue(plan.notes().isEmpty(), "空输入没有例外要留痕: " + plan.notes());
    }

    /**
     * 同一件单元（制品文件名与 mod id 都相同）出现两次仍是调用方错误，排序拒绝而不是挑一个。
     *
     * <p>它与上面那条的分界是「两件不同的制品」还是「一份输入放了两遍」：真冲突由
     * {@code duplicateModId} 以 {@code MOD_ID_DUPLICATE} 拒绝，这里只兜住「输入重复」这种手工构造。
     */
    @Test
    void theSameUnitTwiceIsStillRefused() {
        List<UmIr.Mod> mods = List.of(mod("twice"), mod("twice"));

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> LoadOrder.order(mods, List.of(), evidence()));

        assertTrue(thrown.getMessage().contains("twice"), thrown.getMessage());
    }

    private static int countId(List<UmIr.Mod> mods, String modId) {
        return (int) mods.stream().filter(mod -> mod.mod().id().equals(modId)).count();
    }

    /** 报表里的 id，同 id 的两件用「id@外层制品」区分——否则断言看不出是哪一件。 */
    private static List<String> ids(List<UmIr.Mod> mods) {
        List<String> ids = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            String artifact = mod.artifact().fileName();
            int cut = artifact.indexOf("!/");
            String outer = cut < 0 ? artifact : artifact.substring(0, cut);
            ids.add(mod.mod().id() + "@" + outer.replace(".jar", ""));
        }
        return ids;
    }

    private static List<UmIr.Mod> convertedMods(List<Path> jars) throws IOException {
        LoaderPipeline.Stage stage = new LoaderPipeline().convert(LoaderPipeline.ordered(jars));
        LoaderPipeline.Stage.Converted converted = assertInstanceOf(
                LoaderPipeline.Stage.Converted.class, stage, () -> "转换必须成功: " + stage);
        return converted.mods();
    }

    /**
     * 一件把 {@code sharedlib} 打进 {@code META-INF/jars/} 的父制品，自身必需依赖这份库。
     *
     * <p>嵌套件带真实入口点类字节：只有描述符没有类的内层会被判成桩，拒绝理由变成
     * {@code MOD_METADATA_MISSING}，那条码会把这个用例要验的形态遮掉。
     */
    private static Path parentBundlingLibrary(Path directory, String fileName, String parentId) throws IOException {
        String entrypoint = "com.example.other.OtherMod";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8("""
                {"schemaVersion":1,"id":"%s","version":"1.0.0",
                 "entrypoints":{"main":["%s"]},
                 "depends":{"minecraft":"1.20.1","%s":">=0.4.31"}}
                """.formatted(parentId, entrypoint, SHARED_ID)));
        entries.put(entrypoint.replace('.', '/') + ".class", ModJarBuilder.classBytes(entrypoint));
        entries.put("META-INF/jars/" + SHARED_ID + ".jar", nestedLibrary(directory, parentId));
        return ModJarBuilder.write(directory, fileName, entries);
    }

    /** 两份内容完全相同的库 jar（同一 id、同一版本、同一套类），只差它被谁打了进去。 */
    private static byte[] nestedLibrary(Path directory, String parentId) throws IOException {
        String entrypoint = "com.example.mod.ExampleMod";
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", utf8("""
                {"schemaVersion":1,"id":"%s","version":"0.4.31",
                 "entrypoints":{"main":["%s"]}}
                """.formatted(SHARED_ID, entrypoint)));
        entries.put(entrypoint.replace('.', '/') + ".class", ModJarBuilder.classBytes(entrypoint));
        Path jar = ModJarBuilder.write(
                directory.resolve("nested-" + parentId), SHARED_ID + ".jar", entries);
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

    private static UmIr.Dependency required(String modId) {
        return new UmIr.Dependency(modId, UmIr.DependencyKind.REQUIRED, ">=1.0.0",
                new UmIr.Origin("FABRIC", "fabric.mod.json", "/depends/" + modId));
    }

    private static UmIr.Mod mod(String modId, UmIr.Dependency... dependencies) {
        return new UmIr.Mod(
                UmIr.VERSION,
                "FABRIC",
                UmIr.Side.BOTH,
                new UmIr.Artifact(modId + ".jar", "0".repeat(56) + String.format("%08x", modId.hashCode()), 128L),
                new UmIr.Identity(modId, "1.0.0", modId),
                List.of(),
                List.of(),
                List.of(dependencies),
                List.of());
    }
}
