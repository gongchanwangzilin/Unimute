package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.convert.classification.ClassificationCache;
import dev.unimute.convert.classification.InstanceEvidence;
import dev.unimute.convert.classification.InstanceLocator;
import dev.unimute.convert.classification.Pcl2Setup;
import dev.unimute.convert.classification.Prompt;
import dev.unimute.convert.classification.VersionJsonLoader;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 分类来源的三级判据：<b>实例元数据只筛不造、字节证据只用有无、平票才问人</b>。
 *
 * <p>这里锁的是三件真实事故：
 *
 * <ol>
 *   <li>{@code yacl} 那份 jar 三份描述符声明同一个 modId，旧实现按 {@code Format} 的<b>枚举序</b>取第一个，
 *       把一份零 {@code net/minecraftforge} 字节的制品判成 FORGE 并整件拒绝；</li>
 *   <li>{@code BadOptimizations} 两侧都真的落地——跨格式的实体个数不可比，按个数排会把它判成 FABRIC，
 *       所以证据级只用布尔，平票只按固定序并留 {@code CLASSIFY_TIE}；</li>
 *   <li>{@code journeymap} 的 Forge 制品里带一份报错桩 {@code fabric.mod.json}——实例证据不许把桩洗成真身。</li>
 * </ol>
 */
class ClassificationSourcesTest {

    private static final String FABRIC_ITF = "net/fabricmc/api/ModInitializer";
    private static final String FORGE_MOD = "Lnet/minecraftforge/fml/common/Mod;";

    @Test
    void threeDescriptorsWithOnlyFabricCodeIsFabric(@TempDir Path directory) throws Exception {
        // yacl 的真实形态：三份描述符、同一个 modId，代码全在 Fabric 一侧。
        Path jar = jarWith(
                directory,
                List.of(
                        entry("fabric.mod.json", fabricJson("yacl", "\"main\": [\"com.example.Yacl\"]")),
                        entry("com/example/Yacl.class", implementing("com/example/Yacl")),
                        entry("META-INF/mods.toml", modsToml("yacl")),
                        entry("META-INF/neoforge.mods.toml", modsToml("yacl"))));

        LoaderClaims.Chosen chosen = assertInstanceOf(
                LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.FABRIC, chosen.format());
        assertEquals(LoaderClaims.By.EVIDENCE, chosen.by());
        assertTrue(chosen.hybrid(), "同 id 多份声明都成立时必须说明只加载了一种");
        assertTrue(chosen.basis().contains("E3"), () -> "依据行要写清证据级: " + chosen.basis());
        assertTrue(
                chosen.claims().stream()
                        .anyMatch(claim -> claim.format() == LoaderClaims.Format.FORGE
                                && claim.level() == dev.unimute.convert.classification.EvidenceLevel.E0),
                "Forge 侧只有元数据，必须落在 E0");
    }

    @Test
    void sameEvidenceLevelIsBrokenByFixedOrderAndLeavesTieNote(@TempDir Path directory) throws Exception {
        // BadOptimizations 的形态：两侧都真的落地。证据级相同，只剩固定序能分。
        Path jar = jarWith(
                directory,
                List.of(
                        entry("fabric.mod.json", fabricJson("both", "\"main\": [\"com.example.Fabric\"]")),
                        entry("com/example/Fabric.class", implementing("com/example/Fabric")),
                        entry("META-INF/mods.toml", modsToml("both")),
                        entry("com/example/Forge.class", modAnnotated("com/example/Forge"))));

        LoaderClaims.Chosen chosen = assertInstanceOf(
                LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.FORGE, chosen.format());
        assertEquals(LoaderClaims.By.TIE, chosen.by(), "证据级相同必须记成平票，不许记成证据判定");
        assertTrue(
                chosen.notes().stream().anyMatch(note -> note.startsWith(LoaderClaims.CODE_CLASSIFY_TIE)),
                () -> "平票必须留一行 CLASSIFY_TIE: " + chosen.notes());
    }

    @Test
    void launcherEvidenceNeverCreatesAClaimTheArtifactDoesNotMake(@TempDir Path directory) throws Exception {
        // journeymap 的形态：纯 Forge 制品落进 Fabric 实例。实例只能筛掉制品没做的声明，
        // 不许因为「目录是 Fabric」就给它判 Fabric。
        Path jar = jarWith(
                directory,
                List.of(
                        entry("META-INF/mods.toml", modsToml("journeymap")),
                        entry("com/example/Journeymap.class", modAnnotated("com/example/Journeymap"))));

        LoaderClaims.Chosen chosen = assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(
                SourceJar.open(jar),
                new InstanceEvidence(
                        "C:/instances/fabric",
                        java.util.Optional.of(LoaderClaims.Format.FABRIC),
                        InstanceEvidence.Source.LAUNCHER_PROFILE)));
        assertEquals(LoaderClaims.Format.FORGE, chosen.format());
        assertEquals(LoaderClaims.By.EVIDENCE, chosen.by(), "实例与制品矛盾时不许记成实例判定");
        assertTrue(
                chosen.notes().stream().anyMatch(note -> note.startsWith(LoaderClaims.CODE_LAUNCHER_CONTRADICTS)),
                () -> "矛盾必须留一行: " + chosen.notes());
    }

    @Test
    void launcherEvidenceDecidesWhenTheArtifactItselfOffersBothSides(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                List.of(
                        entry("fabric.mod.json", fabricJson("both", "\"main\": [\"com.example.Fabric\"]")),
                        entry("com/example/Fabric.class", implementing("com/example/Fabric")),
                        entry("META-INF/mods.toml", modsToml("both")),
                        entry("com/example/Forge.class", modAnnotated("com/example/Forge"))));

        LoaderClaims.Chosen chosen = assertInstanceOf(
                LoaderClaims.Chosen.class,
                LoaderClaims.select(
                        SourceJar.open(jar),
                        new InstanceEvidence(
                                "C:/instances/fabric",
                                java.util.Optional.of(LoaderClaims.Format.FABRIC),
                                InstanceEvidence.Source.VERSION_JSON)));
        assertEquals(LoaderClaims.Format.FABRIC, chosen.format());
        assertEquals(LoaderClaims.By.LAUNCHER, chosen.by());
    }

    @Test
    void userChoiceWinsAndIsReusedFromTheCache(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                List.of(
                        entry("fabric.mod.json", fabricJson("both", "\"main\": [\"com.example.Fabric\"]")),
                        entry("com/example/Fabric.class", implementing("com/example/Fabric")),
                        entry("META-INF/mods.toml", modsToml("both")),
                        entry("com/example/Forge.class", modAnnotated("com/example/Forge"))));
        SourceJar view = SourceJar.open(jar);
        List<String> asked = new ArrayList<>();
        Prompt.LoaderAsker asker = prompt -> {
            asked.add(prompt.fileName());
            return Optional.of(LoaderClaims.Format.FABRIC);
        };
        ClassificationCache cache = ClassificationCache.empty();
        LoaderClaims.Chosen answered = assertInstanceOf(
                LoaderClaims.Chosen.class,
                LoaderClaims.select(view, InstanceEvidence.unknown(), cache, asker));
        assertEquals(LoaderClaims.Format.FABRIC, answered.format());
        assertEquals(LoaderClaims.By.USER_CHOICE, answered.by());
        assertEquals(1, asked.size(), "平票只许问一次");

        LoaderClaims.Chosen remembered = assertInstanceOf(
                LoaderClaims.Chosen.class,
                LoaderClaims.select(
                        SourceJar.open(jar),
                        InstanceEvidence.unknown(),
                        cache,
                        prompt -> {
                            throw new AssertionError("缓存命中后不许再问：" + prompt.fileName());
                        }));
        assertEquals(LoaderClaims.Format.FABRIC, remembered.format());
        assertEquals(LoaderClaims.By.CACHE, remembered.by());
    }

    @Test
    void versionJsonDecidesByLoaderMarkerAndIgnoresVanillaParents(@TempDir Path directory) throws Exception {
        Path versions = directory.resolve("versions");
        writeVersion(versions.resolve("1.20.1-fabric"), "1.20.1-fabric", """
                {"id":"1.20.1-fabric","inheritsFrom":"1.20.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
                 "libraries":[{"name":"net.fabricmc:fabric-loader:0.15.11"},{"name":"net.fabricmc:intermediary:1.20.1"}]}
                """);
        writeVersion(versions.resolve("1.20.1"), "1.20.1", "{\"id\":\"1.20.1\",\"mainClass\":\"net.minecraft.client.main.Main\"}");

        VersionJsonLoader.Result fabric =
                VersionJsonLoader.read(versions.resolve("1.20.1-fabric"), "1.20.1-fabric");
        assertTrue(fabric.install().isPresent(), () -> "Fabric 版本 json 必须认出来: " + fabric.observations());
        assertEquals(
                dev.unimute.convert.classification.LoaderFamily.FABRIC, fabric.install().get().family());

        writeVersion(versions.resolve("1.20.1-forge"), "1.20.1-forge", """
                {"id":"1.20.1-forge","inheritsFrom":"1.20.1",
                 "mainClass":"cpw.mods.bootstraplauncher.BootstrapLauncher",
                 "arguments":{"game":["--launchTarget","forgeclient"]},
                 "libraries":[{"name":"net.minecraftforge:fmlloader:1.20.1-47.4.28"}]}
                """);
        VersionJsonLoader.Result forge = VersionJsonLoader.read(versions.resolve("1.20.1-forge"), "1.20.1-forge");
        assertTrue(forge.install().isPresent(), () -> "Forge 版本 json 必须认出来: " + forge.observations());
        assertEquals(
                dev.unimute.convert.classification.LoaderFamily.FORGE, forge.install().get().family());

        VersionJsonLoader.Result vanilla = VersionJsonLoader.read(versions.resolve("1.20.1"), "1.20.1");
        assertTrue(vanilla.install().isEmpty(), "原版 profile 不是加载器版本，不许判成任何一种");
    }

    @Test
    void instanceIsFoundFromTheIsolatedVersionDirectory(@TempDir Path directory) throws Exception {
        Path game = directory.resolve(".minecraft");
        writeVersion(game.resolve("versions").resolve("1.20.1-fabric"), "1.20.1-fabric", """
                {"id":"1.20.1-fabric","inheritsFrom":"1.20.1","mainClass":"net.fabricmc.loader.impl.launch.knot.KnotClient",
                 "libraries":[{"name":"net.fabricmc:fabric-loader:0.15.11"}]}
                """);
        Path mods = game.resolve("versions").resolve("1.20.1-fabric").resolve("mods");
        Files.createDirectories(mods);
        Path jar = ModJarBuilder.write(mods, "some-mod.jar", Map.of("fabric.mod.json", fabricJson("m", "")));

        InstanceEvidence evidence = InstanceLocator.evidence(jar);
        assertTrue(evidence.present(), "版本隔离目录里的制品必须能定位到实例");
        assertEquals(
                java.util.Optional.of(LoaderClaims.Format.FABRIC),
                evidence.family());
        assertEquals(InstanceEvidence.Source.VERSION_JSON, evidence.source());
    }

    @Test
    void pcl2VariableIsNotAPath(@TempDir Path directory) {
        // 用户真实 Setup.ini 的原文片段：值是 PCL 的变量名，不是路径。
        Pcl2Setup.Setup setup = Pcl2Setup.parse(
                directory.resolve("Setup.ini"),
                "Count:9\nLaunchFolderSelect:$HuangyuRSCLIENT\\.minecraft\\\nLaunchVersionSelect:555\n");
        assertTrue(Pcl2Setup.gameFolder(setup).isEmpty(), "PCL 变量名整条作废，不许当路径开目录");
        assertTrue(
                Pcl2Setup.observations(setup).stream().anyMatch(line -> line.startsWith("PCL2_SETUP_VARIABLE")),
                "作废必须留痕");
        assertFalse(setup.entries().containsKey("LaunchFolderSelect")
                && setup.entries().get("LaunchFolderSelect").isBlank());
    }

    @Test
    void uploadExportIsEmptyUntilTheUserSaysYes(@TempDir Path directory) throws Exception {
        ClassificationCache cache = ClassificationCache.empty();
        cache.record("a".repeat(64), LoaderClaims.Format.FABRIC, "EVIDENCE", "E3", List.of("fabric.mod.json"));
        boolean refused = false;
        try {
            dev.unimute.convert.classification.ClassificationExport.toJson(cache);
        } catch (IllegalStateException expected) {
            refused = true;
        }
        assertTrue(refused, "没有明确同意时不许生成任何可上传的内容");

        cache.grantUpload();
        String exported = dev.unimute.convert.classification.ClassificationExport.toJson(cache);
        assertTrue(exported.contains("a".repeat(64)));
        assertTrue(exported.contains("FABRIC"));
        assertFalse(exported.contains("fabric.mod.json"), "上送内容只含 sha256 与加载器，不许带描述符或文件名");
        assertFalse(exported.contains("E3"), "上送内容不带证据级");
    }

    // ---- 制品与实例构造 ----

    private record Entry(String name, byte[] bytes) {}

    private static Entry entry(String name, byte[] bytes) {
        return new Entry(name, bytes);
    }

    private static Path jarWith(Path directory, List<Entry> entries) throws Exception {
        Map<String, byte[]> container = new LinkedHashMap<>();
        for (Entry entry : entries) {
            container.put(entry.name(), entry.bytes());
        }
        return ModJarBuilder.write(directory, "artifact.jar", container);
    }

    private static void writeVersion(Path versionDirectory, String id, String json) throws Exception {
        Files.createDirectories(versionDirectory);
        Files.writeString(versionDirectory.resolve(id + ".json"), json, StandardCharsets.UTF_8);
    }

    private static byte[] fabricJson(String id, String entrypoints) {
        return """
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "1.0.0",
                  "entrypoints": { %s }
                }
                """.formatted(id, entrypoints)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] modsToml(String modId) {
        return """
                modLoader="javafml"
                loaderVersion="[47,)"

                [[mods]]
                modId="%s"
                version="1.0.0"
                """.formatted(modId)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] implementing(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", new String[] {FABRIC_ITF});
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] modAnnotated(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitAnnotation(FORGE_MOD, true).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
