package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.RefusalTally;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 第三轮交付清单里那张「缺口独立计数」表的**可复跑证据**。
 *
 * <p>第三轮当时用一次「跑完即删」的临时探针取数，人工复核指出证据已经不可复现。这里把同一批输入固化成测试：
 * 每一行断言一个桶的计数，因此表里的数字随时可以 `./gradlew test --tests 'dev.unimute.host.RefusalTallyEvidenceTest'`
 * 重新得到。
 *
 * <p>语料来源：全部由 {@link ModJarBuilder} 构造，**非真实模组语料**（见 AGENTS.md 第 10 条）。
 */
class RefusalTallyEvidenceTest {

    private static final String MINECRAFT_ENTRY = "net/minecraft/client/MinecraftClient.class";

    @Test
    void healthyModIsPlannedAndProducesNoRefusal() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/healthy");
        Path host = hostJar(directory.resolve("host"), false);
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(mod), host);

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(LoaderPipeline.Verdict.Planned.class, verdict);
        assertEquals(List.of("examplemod"), planned.modIds());
    }

    @Test
    void hostMissingTheTargetForARequiredMixinCountsAsModDefect() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/gap");
        Path host = hostJar(directory.resolve("host"), true);
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        Map<RefusalTally.Bucket, Integer> counts = countsOf(LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals(Map.of(
                        RefusalTally.Bucket.CAPABILITY_GAP, 0,
                        RefusalTally.Bucket.LOADER_DEFECT, 0,
                        RefusalTally.Bucket.MOD_DEFECT, 1,
                        RefusalTally.Bucket.MOD_CONFLICT, 0),
                counts,
                "required=true 的注入目标缺失是模组声明落空，计入模组缺陷而不是能力缺口");
    }

    @Test
    void incompleteMappingCountsAsLoaderDefectNotGap() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/loader");
        Path host = hostJar(directory.resolve("host"), false);
        Path mod = ModJarBuilder.fabricModWithAccessWidener(directory.resolve("mods"));

        Map<RefusalTally.Bucket, Integer> counts = countsOf(LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals(Map.of(
                        RefusalTally.Bucket.CAPABILITY_GAP, 0,
                        RefusalTally.Bucket.LOADER_DEFECT, 1,
                        RefusalTally.Bucket.MOD_DEFECT, 0,
                        RefusalTally.Bucket.MOD_CONFLICT, 0),
                counts,
                "未映射声明是加载器侧的搬运缺口（UNMAPPED_DECLARATIONS），不在能力缺口桶里");
    }

    @Test
    void brokenMetadataCountsAsModDefectNotGap() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/mod");
        Path host = hostJar(directory.resolve("host"), false);
        Path mod = ModJarBuilder.fabricModMissingVersion(directory.resolve("mods"));

        Map<RefusalTally.Bucket, Integer> counts = countsOf(LoaderPipeline.loadAgainstHostJar(List.of(mod), host));

        assertEquals(Map.of(
                        RefusalTally.Bucket.CAPABILITY_GAP, 0,
                        RefusalTally.Bucket.LOADER_DEFECT, 0,
                        RefusalTally.Bucket.MOD_DEFECT, 1,
                        RefusalTally.Bucket.MOD_CONFLICT, 0),
                counts,
                "模组元数据缺字段是模组自身缺陷，不得计入能力缺口");
    }

    @Test
    void exclusiveSlotFightCountsAsConflictNotGap() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/conflict");
        Path host = hostJar(directory.resolve("host"), false);
        Path first = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));
        Path second = ModJarBuilder.otherMod(directory.resolve("mods"));

        Map<RefusalTally.Bucket, Integer> counts =
                countsOf(LoaderPipeline.loadAgainstHostJar(List.of(first, second), host));

        assertEquals(Map.of(
                        RefusalTally.Bucket.CAPABILITY_GAP, 0,
                        RefusalTally.Bucket.LOADER_DEFECT, 0,
                        RefusalTally.Bucket.MOD_DEFECT, 0,
                        RefusalTally.Bucket.MOD_CONFLICT, 1),
                counts,
                "排他插槽争夺是模组间冲突，不得计入能力缺口");
    }

    /** Forge 制品：合法的 Forge 模组但没有转换器 —— 必须计入能力缺口，不得判成模组缺陷。 */
    @Test
    void forgeArtifactWithoutAConverterCountsAsCapabilityGap() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/forge");
        Path host = hostJar(directory.resolve("host"), false);
        Path forgeMod = ModJarBuilder.write(
                directory.resolve("mods"),
                "forgemod-1.0.0.jar",
                Map.of(
                        "META-INF/mods.toml",
                        """
                        modLoader="javafml"
                        [[mods]]
                        modId="forgemod"
                        version="1.0.0"
                        """.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                        "com/example/ForgeMod.class",
                        ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));

        Map<RefusalTally.Bucket, Integer> counts =
                countsOf(LoaderPipeline.loadAgainstHostJar(List.of(forgeMod), host));
        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(forgeMod), host));

        assertEquals("SOURCE_LOADER_UNSUPPORTED", refused.refusals().get(0).code());
        assertEquals(dev.unimute.failure.FailureKind.LOADER_DEFECT, refused.refusals().get(0).kind(),
                "Forge 制品是模组本身合法、转换器缺失，归因必须是加载器缺陷");
        assertEquals(Map.of(
                        RefusalTally.Bucket.CAPABILITY_GAP, 1,
                        RefusalTally.Bucket.LOADER_DEFECT, 0,
                        RefusalTally.Bucket.MOD_DEFECT, 0,
                        RefusalTally.Bucket.MOD_CONFLICT, 0),
                counts,
                "没有 Forge 转换器是能力缺口，不得混进加载器缺陷桶");
    }

    private static Map<RefusalTally.Bucket, Integer> countsOf(LoaderPipeline.Verdict verdict) {
        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(LoaderPipeline.Verdict.Refused.class, verdict);
        RefusalTally tally = refused.tally();
        Map<RefusalTally.Bucket, Integer> counts = new LinkedHashMap<>();
        for (RefusalTally.Bucket bucket : RefusalTally.Bucket.values()) {
            counts.put(bucket, tally.count(bucket));
        }
        assertTrue(tally.total() == refused.refusals().size(), "统计总数必须等于拒绝记录条数");
        return counts;
    }

    private static Path hostJar(Path directory, boolean omitTargetClass) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        if (!omitTargetClass) {
            entries.put(MINECRAFT_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        }
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
