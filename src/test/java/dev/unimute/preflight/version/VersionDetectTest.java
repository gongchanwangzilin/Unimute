package dev.unimute.preflight.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 版本自动检测：候选版本从制品自己的声明来，命名空间从字节码的名字形态来，每一条都留证据。
 *
 * <p>三类结局各一条，且**唯一变量是制品**：声明覆盖、声明不覆盖、没有声明。判不了的形态
 * （区间语法读不懂）单独一条，记 {@link VersionDetect.Fit#UNCERTAIN}，不当满足也不当不满足。
 */
class VersionDetectTest {

    private static final String HOST = "net/minecraft/class_310";

    @TempDir
    Path temp;

    private VersionTables tables() throws IOException {
        Path directory = temp.resolve("tables");
        com.fasterxml.jackson.databind.node.ObjectNode manifest = TestTables.manifest();
        TestTables.lineage(manifest, "1.20.1", "1.21.1");
        com.fasterxml.jackson.databind.node.ArrayNode tables = manifest.putArray("tables");
        tables.add(TestTables.tableEntry(directory, "1.20.1",
                List.of(TestTables.Row.type("net/minecraft/class_310")), "net/minecraft/"));
        tables.add(TestTables.tableEntry(directory, "1.21.1",
                List.of(TestTables.Row.type("net/minecraft/class_310")), "net/minecraft/"));
        TestTables.writeManifest(directory, manifest);
        return VersionTables.load(directory);
    }

    private Path jar(String fileName, Map<String, String> descriptors) throws IOException {
        return FixtureJars.jar(temp.resolve("jars"), fileName, Map.of("com/example/Calls",
                FixtureJars.spec("com/example/Calls")
                        .call("run", new FixtureJars.Call(HOST, "method_1550", "()V")).bytes()), descriptors);
    }

    @Test
    void aDeclaredRangeSelectsTheVersionsItCovers() throws IOException {
        Path artifact = jar("fabric.jar", Map.of("fabric.mod.json",
                "{\"schemaVersion\":1,\"id\":\"example\",\"depends\":{\"minecraft\":\">=1.20.1 <1.21\"}}"));

        VersionDetect.Detection detection = VersionDetect.detect(artifact, tables());

        assertEquals(List.of("1.20.1"), detection.candidates());
        assertEquals("intermediary", detection.namespace());
        assertEquals(VersionDetect.Fit.OUT_OF_RANGE, detection.fits().get("1.21.1"));
        assertTrue(detection.evidence().stream().anyMatch(line -> line.startsWith("range-check version=1.20.1")),
                "每个版本一条 range-check 证据行");
    }

    @Test
    void anOpenEndedRangeCoversEveryKnownVersion() throws IOException {
        Path artifact = jar("neoforge.jar", Map.of("META-INF/neoforge.mods.toml",
                "modLoader=\"javafml\"\nminecraftVersion=\"[1,)\"\n[[mods]]\nmodId=\"example\"\n"));

        VersionDetect.Detection detection = VersionDetect.detect(artifact, tables());

        assertEquals(List.of("1.20.1", "1.21.1"), detection.candidates());
        assertTrue(detection.descriptors().contains("META-INF/neoforge.mods.toml"));
    }

    @Test
    void noDescriptorMeansNoConstraintNotAnUnreadableOne() throws IOException {
        Path artifact = jar("plain.jar", Map.of());

        VersionDetect.Detection detection = VersionDetect.detect(artifact, tables());

        assertNull(detection.declaredRange());
        assertTrue(detection.descriptors().isEmpty());
        assertEquals(List.of("1.20.1", "1.21.1"), detection.candidates());
        assertEquals(VersionDetect.Fit.UNCONSTRAINED, detection.fits().get("1.20.1"));
    }

    @Test
    void anUnreadableRangeIsUncertainRatherThanMatched() throws IOException {
        Path artifact = jar("broken.jar", Map.of("META-INF/mods.toml",
                "minecraftVersion=\"[1.20.1\"\n[[mods]]\nmodId=\"example\"\n"));

        VersionDetect.Detection detection = VersionDetect.detect(artifact, tables());

        assertTrue(detection.candidates().isEmpty(), "读不懂的区间不许被当成满足");
        assertEquals(VersionDetect.Fit.UNCERTAIN, detection.fits().get("1.20.1"));
    }

    /**
     * 现代 NeoForge 常把约束只写在加载器那一侧：{@code [[dependencies.X]] modId="neoforge"}，没有
     * {@code minecraftVersion}。这条用例钉两件事：描述符**要出现在 {@code descriptors()} 里**（它是「找到了
     * 但没这个键」，不是「制品没有描述符」），以及加载器约束要留成证据行——换算不了 MC 版本是我们的边界，
     * 不是模组没写。
     */
    @Test
    void aDescriptorThatOnlyConstrainsTheLoaderIsStillListedAndStaysUnconstrained() throws IOException {
        Path artifact = FixtureJars.jar(temp.resolve("jars"), "loader-only.jar", Map.of("com/example/Calls",
                FixtureJars.spec("com/example/Calls")
                        .call("run", new FixtureJars.Call(HOST, "method_1550", "()V")).bytes()),
                Map.of("META-INF/neoforge.mods.toml", "modLoader=\"javafml\"\n[[mods]]\nmodId=\"example\"\n"
                        + "[[dependencies.example]]\nmodId=\"neoforge\"\ntype=\"required\"\n"
                        + "versionRange=\"[21.0.110-beta,)\"\n"));

        VersionDetect.Detection detection = VersionDetect.detect(artifact, tables());

        assertEquals(List.of("META-INF/neoforge.mods.toml"), detection.descriptors());
        assertNull(detection.declaredRange(), "加载器约束不是 MC 约束，不许当成区间");
        assertEquals(List.of("1.20.1", "1.21.1"), detection.candidates());
        assertTrue(detection.evidence().stream().anyMatch(line -> line.startsWith("loader-constraint")
                        && line.contains("modId=neoforge") && line.contains("[21.0.110-beta,)")),
                "加载器约束要留成证据行");
    }

    /**
     * 命名空间按**占多数**判，不按「命中即赢」判：真语料里 1.21 的 NeoForge 制品夹着几条 intermediary
     * 名字，命中即赢会把整件判成 intermediary，于是它每一条引用都报「不存在」。
     */
    @Test
    void aFewIntermediaryLeftoversDoNotFlipAMojmapArtifact() throws IOException {
        Path artifact = FixtureJars.jar(temp.resolve("jars"), "mixed.jar", Map.of("com/example/Uses",
                FixtureJars.spec("com/example/Uses")
                        .call("one", new FixtureJars.Call("net/minecraft/client/MinecraftClient", "tick", "()V"))
                        .call("two", new FixtureJars.Call("net/minecraft/world/level/Level", "getTime", "()J"))
                        .call("three", new FixtureJars.Call("net/minecraft/server/MinecraftServer", "run", "()V"))
                        .call("leftover", new FixtureJars.Call("net/minecraft/class_310", "method_1550", "()V"))
                        .bytes()), Map.of());

        VersionDetect.Detection detection = VersionDetect.detect(artifact, tables());

        assertEquals("mojmap", detection.namespace());
        assertTrue(detection.evidence().stream().anyMatch(line -> line.startsWith("namespace-signals")
                        && line.contains("mc.class.intermediary=1") && line.contains("mc.class.official=3")),
                "四格计数要原样写进证据行");
    }

    /**
     * 库类的官方名引用不许把 intermediary 制品判成 mojmap。sodium 0.5.13 的 intermediary 件里官方名
     * 引用 1324 条（几乎全来自 {@code com.mojang.*} 与自带依赖）、{@code class_N} 794 条；按「类名首字母
     * 大写就算官方名」计数，它会判成 mojmap，然后每一条引用都报「不存在」——一次误判伪装成几十条缺口。
     */
    @Test
    void libraryClassesNamedInOfficialStyleDoNotFlipAnIntermediaryArtifact() throws IOException {
        Path artifact = FixtureJars.jar(temp.resolve("jars"), "library-noise.jar", Map.of("com/example/Uses",
                FixtureJars.spec("com/example/Uses")
                        .call("mc1", new FixtureJars.Call("net/minecraft/class_310", "method_1550", "()V"))
                        .call("mc2", new FixtureJars.Call("net/minecraft/class_310", "method_1551", "()V"))
                        .call("lib1", new FixtureJars.Call("com/mojang/blaze3d/GLFW", "init", "()V"))
                        .call("lib2", new FixtureJars.Call("com/mojang/blaze3d/GLX", "init", "()V"))
                        .call("lib3", new FixtureJars.Call("it/unimi/dsi/Util", "run", "()V"))
                        .bytes()), Map.of());

        VersionDetect.Detection detection = VersionDetect.detect(artifact, tables());

        assertEquals("intermediary", detection.namespace());
    }
}
