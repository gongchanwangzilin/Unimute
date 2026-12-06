package dev.unimute.convert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 多加载器描述符的归属判定：按「实质化」判，不按描述符份数判。
 *
 * <p>四件真实制品的形态在这里各有一条用例（journeymap / BadOptimizations / continuity / 只有一份实质化），
 * 依据是审查员对 1.20.1 语料做的三条件标注。
 */
class LoaderClaimsTest {

    private static final String FABRIC_ITF = "net/fabricmc/api/ModInitializer";
    private static final String FORGE_MOD = "Lnet/minecraftforge/fml/common/Mod;";

    @Test
    void fabricStubIsIgnoredWhenForgeSideIsSubstantiated(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                Map.of(
                        "fabric.mod.json",
                        fabricJson("journeymap-wrongloader", "\"preLaunch\": [\"com.example.Wrong\"]"),
                        // 真实 journeymap 的桩类就在制品里、而且真的引用了 1 个 net/fabricmc 类型，
                        // 所以「有类 + 有引用」不足以算实质化，preLaunch 单入口才是判据。
                        "com/example/Wrong.class",
                        implementing("com/example/Wrong"),
                        "META-INF/mods.toml",
                        modsToml("journeymap"),
                        "com/example/Journeymap.class",
                        modAnnotated("com/example/Journeymap")));

        LoaderClaims.Chosen chosen =
                assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.FORGE, chosen.format());
        // 一个判决两条事实：依据面（按什么等级选的、输家输在哪一级）与结论面（这份描述符被判成桩、它是谁、为什么）。
        // 两行都留着，玩家才既知道「凭什么」，也知道「丢了什么」。
        assertEquals(2, chosen.notes().size(), () -> "依据行与桩结论行各一条: " + chosen.notes());
        String stub = chosen.notes().stream()
                .filter(note -> note.startsWith("METADATA_STUB_IGNORED"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺桩结论行: " + chosen.notes()));
        assertTrue(
                stub.startsWith("METADATA_STUB_IGNORED stub=fabric id=journeymap-wrongloader"),
                () -> "痕迹必须带格式与 id: " + stub);
        assertTrue(stub.contains("net/fabricmc"), () -> "理由要写清缺哪一条判据: " + stub);

        String evidence = chosen.notes().stream()
                .filter(note -> note.startsWith("CLASSIFY_EVIDENCE"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("缺依据行: " + chosen.notes()));
        assertTrue(evidence.contains("decisive=SUBSTANTIATED"), () -> "依据行必须写出决定性: " + evidence);
        assertTrue(evidence.contains("NOT_SUBSTANTIATED"), () -> "输家必须写清输在哪一级: " + evidence);
    }

    @Test
    void fabricDescriptorWithoutItsEntrypointClassDoesNotWin(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                Map.of(
                        "fabric.mod.json",
                        fabricJson("badoptimizations", "\"main\": [\"com.example.Absent\"]"),
                        "META-INF/mods.toml",
                        modsToml("badoptimizations"),
                        "com/example/BadOpt.class",
                        modAnnotated("com/example/BadOpt")));

        LoaderClaims.Chosen chosen =
                assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.FORGE, chosen.format());
    }

    @Test
    void bothSubstantiatedUnderOneIdIsHybridAndPrefersForge(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                Map.of(
                        "fabric.mod.json",
                        fabricJson("continuity", "\"main\": [\"com.example.Continuity\"]"),
                        "com/example/Continuity.class",
                        implementing("com/example/Continuity"),
                        "META-INF/mods.toml",
                        modsToml("continuity"),
                        "com/example/ContinuityForge.class",
                        modAnnotated("com/example/ContinuityForge")));

        LoaderClaims.Chosen chosen =
                assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertTrue(chosen.hybrid(), "同 id 两侧都实质化必须走 hybrid，只选一种格式加载");
        assertEquals(LoaderClaims.Format.FORGE, chosen.format());
        assertTrue(
                chosen.notes().get(0).startsWith("HYBRID_FORMAT_CHOSEN format=forge id=continuity notLoaded=[fabric]"),
                () -> "hybrid 必须宣告没加载的那一侧: " + chosen.notes());
    }

    @Test
    void differentIdsBothSubstantiatedIsAmbiguous(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                Map.of(
                        "fabric.mod.json",
                        fabricJson("neomod-fabric", "\"main\": [\"com.example.Neo\"]"),
                        "com/example/Neo.class",
                        implementing("com/example/Neo"),
                        "META-INF/mods.toml",
                        modsToml("neomod-forge"),
                        "com/example/NeoForge.class",
                        modAnnotated("com/example/NeoForge")));

        LoaderClaims.Ambiguous ambiguous =
                assertInstanceOf(LoaderClaims.Ambiguous.class, LoaderClaims.select(SourceJar.open(jar)));
        assertTrue(ambiguous.detail().contains("neomod-fabric"), ambiguous.detail());
        assertTrue(ambiguous.detail().contains("neomod-forge"), ambiguous.detail());
        assertTrue(ambiguous.detail().contains("fabric.mod.json"), ambiguous.detail());
        assertTrue(ambiguous.detail().contains("META-INF/mods.toml"), ambiguous.detail());
    }

    @Test
    void singleSubstantiatedFabricDescriptorCarriesNoNote(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                Map.of(
                        "fabric.mod.json",
                        fabricJson("lone-mod", "\"main\": [\"com.example.Lone\"]"),
                        "com/example/Lone.class",
                        implementing("com/example/Lone")));

        LoaderClaims.Chosen chosen =
                assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.FABRIC, chosen.format());
        assertTrue(chosen.notes().isEmpty(), () -> "只有一份实质化描述符时不该有额外观测: " + chosen.notes());
    }

    @Test
    void descriptorsWithoutCodeEvidenceAreUnsubstantiatedNotMissing(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                Map.of(
                        "fabric.mod.json",
                        fabricJson("stub-only", "\"preLaunch\": [\"com.example.Stub\"]"),
                        "com/example/Stub.class",
                        plain("com/example/Stub")));

        LoaderClaims.Unsubstantiated unsubstantiated =
                assertInstanceOf(LoaderClaims.Unsubstantiated.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(1, unsubstantiated.claims().size());
        assertTrue(unsubstantiated.detail().contains("net/fabricmc"), unsubstantiated.detail());
    }

    @Test
    void libraryWithoutEntrypointsIsSubstantiatedByItsLanguageAdapter(@TempDir Path directory)
            throws Exception {
        // fabric-language-kotlin 实测形态：一条 entrypoint 都不声明，实质化对象是语言适配器类。
        Path jar = jarWith(
                directory,
                Map.of(
                        "fabric.mod.json",
                        """
                        {
                          "schemaVersion": 1,
                          "id": "fabric-language-kotlin",
                          "version": "1.14.2",
                          "languageAdapters": { "kotlin": "com.example.KotlinAdapter" }
                        }
                        """
                                .getBytes(StandardCharsets.UTF_8),
                        "com/example/KotlinAdapter.class",
                        implementing("com/example/KotlinAdapter")));

        LoaderClaims.Chosen chosen =
                assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.FABRIC, chosen.format());
        String evidence = chosen.claims().get(0).evidence();
        assertTrue(evidence.contains("languageAdapters 1/1"), () -> "证据要写清哪一类落地: " + evidence);
        assertTrue(evidence.contains("entrypoints 未声明"), () -> "证据要写清哪一类没声明: " + evidence);
    }

    @Test
    void neoforgeDescriptorIsReadAsItsOwnFormat(@TempDir Path directory) throws Exception {
        Path jar = jarWith(
                directory,
                Map.of(
                        "META-INF/neoforge.mods.toml",
                        modsToml("neomod"),
                        "com/example/NeoMod.class",
                        modAnnotated("com/example/NeoMod")));

        LoaderClaims.Chosen chosen =
                assertInstanceOf(LoaderClaims.Chosen.class, LoaderClaims.select(SourceJar.open(jar)));
        assertEquals(LoaderClaims.Format.NEOFORGE, chosen.format());
        assertEquals("neomod", chosen.claims().get(0).declaredId());
    }

    // ---- 制品构造 ----

    private static Path jarWith(Path directory, Map<String, byte[]> entries) throws Exception {
        Map<String, byte[]> container = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            container.put(entry.getKey(), entry.getValue());
        }
        return ModJarBuilder.write(directory, "artifact.jar", container);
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

    private static byte[] plain(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitEnd();
        return writer.toByteArray();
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
