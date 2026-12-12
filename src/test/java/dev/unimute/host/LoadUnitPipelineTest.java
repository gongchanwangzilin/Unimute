package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.ir.UmIr;
import dev.unimute.testsupport.ModJarBuilder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * 装载单元走的是产品那条路：{@link LoaderPipeline#convert} 交出的 {@link LoaderPipeline.Stage.Converted}
 * 与逐件判决 {@link LoaderPipeline.ArtifactOutcome} 都必须带着单元清单。
 *
 * <p>为什么必须是这条用例而不是只测 {@code convert/LoadUnits}：仓里已经踩过「测试走便民入口、产品走另一条」
 * 的坑（引导链证据作废那次）。单元层的唯一消费者是装配层，所以证据必须在装配层的返回值上。
 */
class LoadUnitPipelineTest {

    private static final String FABRIC_JSON = "fabric.mod.json";
    private static final String MODS_TOML = "META-INF/mods.toml";
    private static final String NEOFORGE_TOML = "META-INF/neoforge.mods.toml";

    @Test
    void singleDeclarationArtifactCarriesExactlyOneUnit(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson("singlemod", "1.0.0"),
                "com/example/Probe.class", implementing("com/example/Probe")));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(jar)));

        LoaderPipeline.Stage.Converted converted =
                assertInstanceOf(LoaderPipeline.Stage.Converted.class, stage, () -> "转换必须成功: " + stage);
        assertEquals(1, converted.mods().size(), "单声明制品仍然是一个 Mod");
        assertEquals(1, converted.units().size(), () -> "单元清单必须随阶段结果交出: " + converted.units());
        assertEquals("singlemod", converted.units().get(0).modId());
        assertEquals(UmIr.UnitSharing.EXCLUSIVE, converted.units().get(0).sharing());

        LoaderPipeline.ArtifactOutcome outcome = pipeline.artifactOutcomes().get(0);
        assertFalse(outcome.refused());
        assertEquals(1, outcome.units().size(), "逐件判决也要带单元清单（A3/A5/A6 读这一份）");
        assertEquals(converted.units(), outcome.units(), "阶段结果与逐件判决说同一个事实");
    }

    @Test
    void everyDeclarationOfAMultiDescriptorArtifactIsReported(@TempDir Path directory) throws Exception {
        String id = "yet_another_config_lib_v3";
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson(id, "3.6.6+1.20.1-fabric"),
                "com/example/Probe.class", implementing("com/example/Probe"),
                MODS_TOML, modsToml(id, "3.6.6+1.20.1-fabric"),
                NEOFORGE_TOML, neoforgeToml(id, "3.6.6+1.20.1-fabric")));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(jar)));

        LoaderPipeline.Stage.Converted converted =
                assertInstanceOf(LoaderPipeline.Stage.Converted.class, stage, () -> "转换必须成功: " + stage);
        Set<String> descriptors = new TreeSet<>();
        for (UmIr.LoadUnit unit : converted.units()) {
            descriptors.add(unit.descriptor());
        }
        assertEquals(Set.of(FABRIC_JSON, MODS_TOML, NEOFORGE_TOML), descriptors,
                () -> "三份声明都要出现在单元清单里: " + converted.units());
        // 单元是制品级事实：Mod 仍然按选中的那一种格式产出一份（拆分/去重是 A3 的事）。
        assertEquals(1, converted.mods().size(), "A2 只做展开，不改 Mod 的数量");
        assertEquals(converted.units(), pipeline.artifactOutcomes().get(0).units());
    }

    @Test
    void twoVersionsUnderOneIdRefuseTheArtifactWithItsCode(@TempDir Path directory) throws Exception {
        Path jar = jar(directory, entries(
                FABRIC_JSON, fabricJson("dualmod", "1.0.0"),
                "com/example/Probe.class", implementing("com/example/Probe"),
                MODS_TOML, modsToml("dualmod", "2.0.0"),
                "com/example/ForgeMod.class", modAnnotated("com/example/ForgeMod")));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Stage stage = pipeline.convert(LoaderPipeline.ordered(List.of(jar)));

        LoaderPipeline.Stage.Refused refused =
                assertInstanceOf(LoaderPipeline.Stage.Refused.class, stage, () -> "同 id 两个版本必须拒绝: " + stage);
        assertEquals(1, refused.refusals().size());
        assertEquals("MOD_ID_DECLARED_TWICE", refused.refusals().get(0).code(),
                "码与证据原样交出，这里不许换码");
        assertTrue(refused.refusals().get(0).detail().contains("2.0.0"),
                () -> "拒绝理由要带两份原文: " + refused.refusals().get(0).detail());
        LoaderPipeline.ArtifactOutcome outcome = pipeline.artifactOutcomes().get(0);
        assertTrue(outcome.refused());
        assertTrue(outcome.units().isEmpty(), "拒绝时没有单元清单");
    }

    // ---- 夹具 ----

    private static Path jar(Path directory, Map<String, byte[]> entries) throws Exception {
        return ModJarBuilder.write(directory, "artifact.jar", entries);
    }

    private static Map<String, byte[]> entries(Object... pairs) {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            Object value = pairs[index + 1];
            entries.put(
                    (String) pairs[index],
                    value instanceof String text ? text.getBytes(StandardCharsets.UTF_8) : (byte[]) value);
        }
        return entries;
    }

    private static String fabricJson(String id, String version) {
        return """
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "%s",
                  "entrypoints": { "main": ["com.example.Probe"] }
                }
                """.formatted(id, version);
    }

    private static String modsToml(String modId, String version) {
        return """
                modLoader="javafml"
                loaderVersion="[47,)"

                [[mods]]
                modId="%s"
                version="%s"
                """.formatted(modId, version);
    }

    private static String neoforgeToml(String modId, String version) {
        return """
                modLoader="javafml"
                loaderVersion="[1,)"

                [[mods]]
                modId="%s"
                version="%s"
                """.formatted(modId, version);
    }

    private static byte[] implementing(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(
                Opcodes.V17,
                Opcodes.ACC_PUBLIC,
                internalName,
                null,
                "java/lang/Object",
                new String[] {"net/fabricmc/api/ModInitializer"});
        writer.visitEnd();
        return writer.toByteArray();
    }

    private static byte[] modAnnotated(String internalName) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        writer.visitAnnotation("Lnet/minecraftforge/fml/common/Mod;", true).visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }
}
