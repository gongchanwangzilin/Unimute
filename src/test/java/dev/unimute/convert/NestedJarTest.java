package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 嵌套 jar 展开（Fabric 的 {@code META-INF/jars/}、Forge 的 {@code META-INF/jarjar/}）。
 *
 * <p>为什么必须真做：整个 Fabric 生态的地基 {@code fabric-api} 把实体内容放在嵌套内置模块里，
 * 只读外层元数据会让它「没有任何入口点与 mixin」——那是「我们没读到」被记成「模组没声明」。
 * 展开必须与外层共用同一套配额，否则「外层小、内层大」的压缩炸弹正好从这条缝里进来。
 */
class NestedJarTest {

    private static final String NESTED = "META-INF/jars/inner-1.0.0.jar";

    @Test
    void exposesNestedJarAsAViewWhoseEntriesLookLikeTheOuterOnes(@TempDir Path directory) throws IOException {
        Path jar = jarWithNested(directory, nestedModJar());

        SourceJar opened = SourceJar.open(jar);

        assertEquals(java.util.List.of(NESTED), opened.nestedJars(), "嵌套容器本身要能被枚举出来");
        SourceJar inner = opened.sub(NESTED).orElseThrow();
        assertTrue(inner.has("fabric.mod.json"), "视图内的条目名不带容器前缀");
        assertEquals("META-INF/jars/inner-1.0.0.jar!/fabric.mod.json", inner.qualify("fabric.mod.json"), "证据路径要带容器前缀");
        assertTrue(inner.fileName().contains(NESTED), "拒绝记录必须能指到嵌套容器");
    }

    /** 嵌套 jar 里的条目计入同一份预算：外层条目很少，但总字节超限仍按配额拒绝。 */
    @Test
    void countsNestedContentAgainstTheSharedQuota(@TempDir Path directory) throws IOException {
        Map<String, byte[]> inner = new LinkedHashMap<>();
        inner.put("fabric.mod.json", "{}".getBytes(StandardCharsets.UTF_8));
        inner.put("big.bin", new byte[40 * 1024 * 1024]);

        Path jar = jarWithNested(directory, ManifestMixinConfigsTest.jarBytes(inner));

        SourceJar.Outcome.Refused refused =
                assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ENTRY_TOO_LARGE, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind(), "配额超限是本加载器的策略上限");
        assertTrue(refused.refusal().detail().contains(NESTED), "理由要点名是哪个嵌套容器里的条目: "
                + refused.refusal().detail());
    }

    /** 嵌套 jar 内部也不能出现逃逸路径。 */
    @Test
    void refusesPathEscapeInsideANestedJar(@TempDir Path directory) throws IOException {
        Map<String, byte[]> inner = new LinkedHashMap<>();
        inner.put("fabric.mod.json", "{}".getBytes(StandardCharsets.UTF_8));
        inner.put("../Evil.class", new byte[] {1, 2, 3});

        Path jar = jarWithNested(directory, ManifestMixinConfigsTest.jarBytes(inner));

        SourceJar.Outcome.Refused refused =
                assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ENTRY_PATH_ESCAPES, refused.refusal().code());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusal().kind(), "逃逸是制品自身的问题");
        assertTrue(refused.refusal().detail().contains("../Evil.class"), refused.refusal().detail());
    }

    /** 嵌套 jar 本身是坏 zip → 显式拒绝码，不许被当成「内层没有条目」。 */
    @Test
    void refusesANestedJarThatIsNotAResolvableZip(@TempDir Path directory) throws IOException {
        Path jar = jarWithNested(directory, "这不是 zip".getBytes(StandardCharsets.UTF_8));

        SourceJar.Outcome.Refused refused =
                assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_ARTIFACT_UNREADABLE, refused.refusal().code());
        assertTrue(refused.refusal().detail().contains(NESTED), refused.refusal().detail());
    }

    /** 超过深度上限按配额拒绝，而不是无限递归展开。 */
    /** 真实语料最深 2 层（例如 ForgeConfigAPIPort）；第 3 层才开始拒绝，否则会误杀真实制品。 */
    @Test
    void allowsTwoLevelsOfNesting(@TempDir Path directory) throws IOException {
        Map<String, byte[]> innermost = new LinkedHashMap<>();
        innermost.put("fabric.mod.json", "{}".getBytes(StandardCharsets.UTF_8));
        Map<String, byte[]> middle = new LinkedHashMap<>();
        middle.put("META-INF/jars/innermost.jar", ManifestMixinConfigsTest.jarBytes(innermost));

        SourceJar opened = SourceJar.open(jarWithNested(directory, ManifestMixinConfigsTest.jarBytes(middle)));

        assertEquals(NESTED, opened.nestedJars().get(0));
        assertTrue(opened.sub(NESTED).orElseThrow().nestedJars().contains("META-INF/jars/innermost.jar"));
    }

    @Test
    void refusesNestingDeeperThanTheLimit(@TempDir Path directory) throws IOException {
        Map<String, byte[]> payload = new LinkedHashMap<>();
        payload.put("fabric.mod.json", "{}".getBytes(StandardCharsets.UTF_8));
        byte[] current = ManifestMixinConfigsTest.jarBytes(payload);
        for (int level = 1; level <= SourceJar.MAX_NESTED_DEPTH; level++) {
            Map<String, byte[]> wrapper = new LinkedHashMap<>();
            wrapper.put("META-INF/jars/level" + level + ".jar", current);
            current = ManifestMixinConfigsTest.jarBytes(wrapper);
        }

        Path jar = jarWithNested(directory, current);

        SourceJar.Outcome.Refused refused =
                assertInstanceOf(SourceJar.Outcome.Refused.class, SourceJar.read(jar));

        assertEquals(SourceJar.CODE_NESTED_TOO_DEEP, refused.refusal().code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusal().kind());
    }

    /** 没有嵌套 jar 的制品不受影响：nestedJars() 为空，内容仍是外层那些条目。 */
    @Test
    void leavesPlainArtifactsUntouched(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory);

        SourceJar opened = SourceJar.open(jar);

        assertTrue(opened.nestedJars().isEmpty());
        assertTrue(opened.has("fabric.mod.json"));
        assertThrows(java.util.NoSuchElementException.class, () -> opened.requireEntry(NESTED));
    }

    private static byte[] nestedModJar() throws IOException {
        Map<String, byte[]> inner = new LinkedHashMap<>();
        inner.put("fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"inner\"}".getBytes(StandardCharsets.UTF_8));
        return ManifestMixinConfigsTest.jarBytes(inner);
    }

    private static Path jarWithNested(Path directory, byte[] nestedBytes) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("fabric.mod.json", "{\"schemaVersion\":1,\"id\":\"outer\"}".getBytes(StandardCharsets.UTF_8));
        entries.put(NESTED, nestedBytes);
        Files.createDirectories(directory);
        return ModJarBuilder.write(directory, "outer-1.0.0.jar", entries);
    }
}
