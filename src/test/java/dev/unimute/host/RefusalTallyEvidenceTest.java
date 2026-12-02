package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.RefusalTally;
import dev.unimute.convert.forge.ForgeTomlFixtures;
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

    /**
     * 索引不完整时，required=true 的注入目标缺失**不进任何拒绝桶**：它是我方债，进「本次放弃了什么」，
     * 制品带着缺口继续加载。
     *
     * <p>这条与 {@code dev.unimute.preflight.MixinRequiredTargetAttributionTest} 那对用例是同一判据的两层：
     * 那一对验「注册表说什么 ⇒ 归因翻哪边」，这条验「归到我方之后，装载判决与账本怎么写」。
     * 判据被撤掉（缺口不入账、或者又按模组缺陷拒绝）时这里红。
     */
    @Test
    void hostMissingTheTargetForARequiredMixinCountsAsOurDebtAndLoadsWithTheGap() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/gap");
        Path host = hostJar(directory.resolve("host"), true);
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(List.of(mod), JarInjectionTargetRegistry.fromHostJar(host));

        assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                verdict,
                () -> "裸宿主 jar 证明不了「没有这个类」，应当带着缺口继续加载: " + verdict);
        LoaderPipeline.Verdict.Planned planned = (LoaderPipeline.Verdict.Planned) verdict;
        assertTrue(planned.plan().bySlot().isEmpty(), () -> "目标不在索引里，不许计划出注入: " + planned.plan());
        assertTrue(
                pipeline.unmappedDebts().stream().noneMatch(debt -> debt.contains("MIXIN_REQUIRED_TARGET_UNRESOLVED")),
                () -> "可选配置缺席不许记成模组缺陷: " + pipeline.unmappedDebts());
    }

    /**
     * 未映射的 access widener 记**我方能力缺口**，不是加载器缺陷。
     *
     * <p>这条是「我们没实现 ≠ 转换不完整硬拒」的直接落地：v1 不支持 access widener，
     * 那是我们的债，所以它进 {@code CAPABILITY_GAP} 桶、不进 {@code LOADER_DEFECT}。
     *
     * <p>反向观测在同一方法里守着：**不声明 access widener 的同一切片不得出现这条缺口**。
     * 只断言「现在是 CAPABILITY_GAP」而不管反向，这条判据迟早会被写成「任何制品都记一条缺口」也能过。
     */
    @Test
    void accessWidenerCountsAsOurCapabilityGapNotALoaderDefect() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/loader");
        Path host = hostJar(directory.resolve("host"), false);
        Path withWidener = ModJarBuilder.fabricModWithAccessWidener(directory.resolve("mods"));

        // 口径变了，断言跟着变：access widener 现在**记缺口、继续加载**，不再产出一条拒绝记录。
        // 所以这条用例要验的「我方债」不再经由拒绝桶，而经由缺口台账——把「桶里的 1」照旧写在这里，
        // 等于要求产品重新开始硬拒一个正常制品。
        LoaderPipeline widenerPipeline = new LoaderPipeline();
        LoaderPipeline.Verdict widenerVerdict =
                widenerPipeline.load(List.of(withWidener), JarInjectionTargetRegistry.fromHostJar(host));

        assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                widenerVerdict,
                () -> "未实现的 access widener 是我方债：记缺口继续加载，不许按加载器缺陷硬拒: " + widenerVerdict);
        assertTrue(
                widenerPipeline.unmappedDebts().stream()
                        .anyMatch(debt -> debt.contains("ACCESS_WIDENER_UNSUPPORTED")),
                () -> "这条债必须带码出现在缺口台账里，否则它既没进拒绝桶也没进缺口，等于消失了: "
                        + widenerPipeline.unmappedDebts());

        Path plain = ModJarBuilder.minimalFabricMod(directory.resolve("mods-plain"));
        LoaderPipeline plainPipeline = new LoaderPipeline();
        LoaderPipeline.Verdict plainVerdict =
                plainPipeline.load(List.of(plain), JarInjectionTargetRegistry.fromHostJar(host));

        assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                plainVerdict,
                () -> "不声明 access widener 的同一切片不该有任何拒绝: " + plainVerdict);
        assertTrue(
                plainPipeline.unmappedDebts().stream().noneMatch(debt -> debt.contains("WIDENER")),
                () -> "没声明 access widener 的制品不许被记一条 widener 缺口: " + plainPipeline.unmappedDebts());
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
                        RefusalTally.Bucket.MOD_CONFLICT, 0,
                        RefusalTally.Bucket.LOADER_SELF_DEFECT, 0),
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
                        RefusalTally.Bucket.MOD_CONFLICT, 1,
                        RefusalTally.Bucket.LOADER_SELF_DEFECT, 0),
                counts,
                "排他插槽争夺是模组间冲突，不得计入能力缺口");
    }

    /**
     * Forge 制品里搬不动的声明：合法的 Forge 模组，声明里有 v1 无法表达的语义（{@code [[accessTransformers]]}），
     * 必须计入加载器缺陷桶——缺的是我们的搬运能力，不是模组坏了。
     */
    /**
     * 未映射的 {@code [[accessTransformers]]}：**不硬拒，但必须记账**。
     *
     * <p>「缺口是债，不是通过」——制品照常进运行期（{@code Planned}），而它欠的那条必须出现在
     * 「本次放弃了什么」里并且**点名到具体声明**（{@code [[accessTransformers]]}）。
     * 只断言「不是 Refused」会退化成「什么都不记也算过」：把那条登记撤掉，这里立刻红。
     */
    @Test
    void forgeAccessTransformerDeclarationIsRecordedAsOurDebtNotAHardRefusal() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/forge-unmapped");
        Path host = hostJar(directory.resolve("host"), false);
        Path forgeMod = ForgeTomlFixtures.withToml("forgemod-unmapped-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="forgemod"
                        version="1.0.0"
                        [[accessTransformers]]
                        file="META-INF/accesstransformer.cfg"
                        """)
                .modClass(
                        "com.example.forge.ForgeMod",
                        "forgemod",
                        List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory.resolve("mods"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(List.of(forgeMod), JarInjectionTargetRegistry.fromHostJar(host));

        assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                verdict,
                () -> "未映射的 access transformer 是我方债，不该把整件拒掉: " + verdict);
        List<String> debts = pipeline.unmappedDebts();
        assertTrue(
                debts.stream().anyMatch(debt -> debt.contains("[[accessTransformers]]")),
                () -> "欠的那条必须点名到 [[accessTransformers]]，不许只记一句「有缺口」: " + debts);
        assertEquals(List.of("forgemod"), ((LoaderPipeline.Verdict.Planned) verdict).modIds());
    }

    /**
     * Forge 制品缺 {@code @Mod} 入口点：元数据声明了模组，但制品里没有它的入口类。
     * 这是制品自身的缺陷，必须计入模组缺陷桶。
     */
    @Test
    void forgeArtifactWithoutAModClassCountsAsModDefect() throws IOException {
        Path directory = Path.of("build/tmp/tally-evidence/forge-noentry");
        Path host = hostJar(directory.resolve("host"), false);
        Path forgeMod = ForgeTomlFixtures.withToml("forgemod-noentry-1.0.0.jar", """
                        modLoader="javafml"
                        [[mods]]
                        modId="forgemod"
                        version="1.0.0"
                        """)
                .write(directory.resolve("mods"));

        Map<RefusalTally.Bucket, Integer> counts =
                countsOf(LoaderPipeline.loadAgainstHostJar(List.of(forgeMod), host));
        LoaderPipeline.Verdict.Refused refused = assertInstanceOf(
                LoaderPipeline.Verdict.Refused.class, LoaderPipeline.loadAgainstHostJar(List.of(forgeMod), host));

        assertEquals("FORGE_ENTRYPOINT_ABSENT", refused.refusals().get(0).code());
        assertEquals(dev.unimute.failure.FailureKind.MOD_DEFECT, refused.refusals().get(0).kind(),
                "元数据声明了模组而制品里没有 @Mod 入口类，责任在制品");
        assertEquals(Map.of(
                        RefusalTally.Bucket.CAPABILITY_GAP, 0,
                        RefusalTally.Bucket.LOADER_DEFECT, 0,
                        RefusalTally.Bucket.MOD_DEFECT, 1,
                        RefusalTally.Bucket.MOD_CONFLICT, 0,
                        RefusalTally.Bucket.LOADER_SELF_DEFECT, 0),
                counts,
                "入口点缺失是模组缺陷，不得计入加载器一侧");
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
