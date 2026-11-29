package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.failure.RefusalTally;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.MixinPreflight;
import dev.unimute.preflight.host.JarInjectionTargetRegistry;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 装配层的端到端契约：宿主 jar 的类结构决定注入目标是否可解析，多模组共享一个静态计划，
 * 任一环节拒绝即整体拒绝。
 */
class LoaderPipelineTest {

    private static final String MINECRAFT_ENTRY = "net/minecraft/client/MinecraftClient.class";
    private static final String NEO_MOD_CLASS = "com.example.neoforge.NeoExampleMod";

    @Test
    void plansAModAgainstARealHostJar(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals(List.of("examplemod"), planned.modIds());
        String slot = "net.minecraft.client.MinecraftClient#tick()V";
        assertEquals(1, planned.plan().bySlot().get(slot).size());
        assertEquals("examplemod", planned.plan().bySlot().get(slot).get(0).modId());
        assertEquals(UmIr.InjectionStrategy.OVERWRITE, planned.plan().bySlot().get(slot).get(0).strategy());
    }

    @Test
    void refusesWholeLoadWhenHostLacksTheInjectionTarget(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of(MINECRAFT_ENTRY));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals(1, refused.refusals().size());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusals().get(0).kind(),
                "required=true 的注入目标缺失是模组声明落空");
        assertEquals("MIXIN_REQUIRED_TARGET_UNRESOLVED", refused.refusals().get(0).code());
        assertTrue(refused.refusals().get(0).detail().contains("MIXIN_TARGET_CLASS_UNRESOLVED"));
    }

    @Test
    void refusesBeforePreflightWhenConversionIsIncomplete(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path incomplete = ModJarBuilder.fabricModWithAccessWidener(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(incomplete), host));

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusals().get(0).code());
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusals().get(0).kind());
    }

    @Test
    void refusesWhenTwoModsFightOverTheSameExclusiveSlot(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path first = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path second = ModJarBuilder.otherMod(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(first, second), host));

        assertEquals(FailureKind.MOD_CONFLICT, refused.refusals().get(0).kind());
        assertEquals("MIXIN_SLOT_EXCLUSIVE_CONFLICT", refused.refusals().get(0).code());
    }

    @Test
    void planningIsDeterministic(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline.Verdict first = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);
        LoaderPipeline.Verdict second = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);

        assertEquals(first, second, "同一输入两次装配必须产出同一结论与同一计划");
        assertTrue(first instanceof LoaderPipeline.Verdict.Planned);
    }

    @Test
    void plansARealNeoForgeModThroughTheNeoForgePath(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(NEO_MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals(List.of("neomod"), planned.modIds(), "模组身份必须来自 neoforge.mods.toml 的 [[mods]]");
        String slot = "net.minecraft.client.MinecraftClient#tick()V";
        assertEquals(1, planned.plan().bySlot().size(), "计划里的插槽只能来自 [[mixins]] 指向的那份配置");
        assertEquals(1, planned.plan().bySlot().get(slot).size());
        assertEquals("neomod", planned.plan().bySlot().get(slot).get(0).modId());
        assertEquals(UmIr.InjectionStrategy.OVERWRITE, planned.plan().bySlot().get(slot).get(0).strategy());
    }

    @Test
    void plansNeoForgeModDeterministically(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.neoForge("neomod-1.2.3.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(NEO_MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        assertEquals(
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host),
                LoaderPipeline.loadAgainstHostJar(List.of(mod), host),
                "同一 NeoForge 制品两次装配必须产出同一判决与同一计划");
    }

    /** 唯一缺陷在依赖段：只有真的走 M3 的依赖映射，pipeline 才会给出这条拒绝。 */
    @Test
    void refusesThroughTheNeoForgeDependencyMappingWhenDeclarationsAreUnmapped(@TempDir Path directory)
            throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace(
                                "versionRange=\"[21.1,22)\"", "versionRange=\"[21.1,22)\"\nside=\"CLIENT\""))
                .modClass(NEO_MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals("UNMAPPED_DECLARATIONS", refused.refusals().get(0).code());
        assertTrue(refused.refusals().get(0).detail().contains("[[dependencies.neomod]]"));
        assertTrue(refused.refusals().get(0).detail().contains("side"));
    }

    @Test
    void stubMetadataIsIgnoredAndTheSubstantiatedLoaderIsChosen(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.neoForge("ambiguous-1.0.0.jar", ModJarBuilder.NEOFORGE_METADATA)
                .modClass(NEO_MOD_CLASS, "neomod", true)
                .entry("fabric.mod.json", ModJarBuilder.MINIMAL_METADATA)
                .write(directory.resolve("mods"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict =
                pipeline.load(List.of(mod), JarInjectionTargetRegistry.fromHostJar(host));

        assertInstanceOf(LoaderPipeline.Verdict.Planned.class, verdict);
        List<String> notes = pipeline.formatNotes();
        assertTrue(
                notes.stream()
                        .anyMatch(note -> note.startsWith("METADATA_STUB_IGNORED stub=fabric")
                                && note.contains("descriptor=fabric.mod.json")),
                () -> "被忽略的桩必须指名是哪一份描述符，实际台账: " + notes);
    }

    @Test
    void refusesWhenArtifactCarriesNoLoaderMetadata(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.write(
                directory.resolve("mods"),
                "plainmod-1.0.0.jar",
                Map.of(
                        "com/example/mixin/ExampleMixin.class",
                        ModJarBuilder.classBytes("com.example.mixin.ExampleMixin")));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals("MOD_METADATA_MISSING", refused.refusals().get(0).code());
        assertEquals(FailureKind.MOD_DEFECT, refused.refusals().get(0).kind());
        assertTrue(refused.refusals().get(0).detail().contains("fabric.mod.json"));
        assertTrue(refused.refusals().get(0).detail().contains("META-INF/neoforge.mods.toml"));
    }

    @Test
    void gapRefusalsAreCountedSeparatelyFromLoaderDefects(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of(MINECRAFT_ENTRY));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        RefusalTally tally = refused.tally();
        assertEquals(0, tally.count(RefusalTally.Bucket.CAPABILITY_GAP));
        assertEquals(0, tally.count(RefusalTally.Bucket.LOADER_DEFECT));
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_DEFECT), "required=true 的目标缺失按模组缺陷计数");
        assertEquals(1, tally.total());
    }

    @Test
    void modSideRefusalsDoNotEnterTheGapBucket(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path broken = ModJarBuilder.fabricModMissingVersion(directory.resolve("mods"));

        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(broken), host));

        RefusalTally tally = refused.tally();
        assertEquals(0, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), "模组自身缺陷不是能力缺口");
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_DEFECT));
        assertEquals(0, tally.count(RefusalTally.Bucket.LOADER_DEFECT));
    }

    /** 宿主 jar：包含 MinecraftClient（可选包含 tick 方法），用来区分“类缺失”与“成员缺失”。 */
    private static Path hostJarWithout(Path directory, List<String> omittedEntries) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MINECRAFT_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        omittedEntries.forEach(entries::remove);
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
