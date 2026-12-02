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
}
