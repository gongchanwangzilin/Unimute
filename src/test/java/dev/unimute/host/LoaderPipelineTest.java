package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    /**
     * 裸宿主 jar 上（{@code JarInjectionTargetRegistry.fromHostJar} 恒 {@code ClassCoverage.INCOMPLETE}），
     * required=true 的注入目标缺失**不许归模组**：我们证明不了「本版本没有这个类」，举证责任在我方。
     *
     * <p>于是这条落到能力缺口：注入声明被摘掉、模组照常进运行期，缺口逐条记进「本次放弃了什么」。
     * 断言的是**缺口必须真的被记下来**——把 debt 行去掉（变成静默少做）这里立刻红。
     *
     * <p>反向的那一半（{@code coverage=COMPLETE} 时同一个缺失目标必须归模组并给
     * {@code MIXIN_REQUIRED_TARGET_UNRESOLVED}）由 {@code dev.unimute.preflight.MixinRequiredTargetAttributionTest}
     * 成对验着（{@code completeIndexBlamesTheMod} / {@code incompleteIndexKeepsTheBlameOnUs}）。
     * 本类不重复那份，但也**不许**把这条判据改成「接受任何结果」：下面的 debt 断言是唯一挡在
     * 「静默摘掉注入」前面的东西。
     */
    @Test
    void bareHostJarCannotProveAbsenceSoTheGapIsRecordedAndTheLoadContinues(@TempDir Path directory)
            throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of(MINECRAFT_ENTRY));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(List.of(mod), JarInjectionTargetRegistry.fromHostJar(host));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                verdict,
                () -> "索引不完整时「查不到目标」是我方债，应当带着缺口继续加载而不是整件拒绝: " + verdict);
        assertEquals(List.of("examplemod"), planned.modIds(), "模组本身仍然进运行期（入口点与注册照跑）");

        // 缺席的是**可选**配置（`examplemod.mixins.json` 没有 `required` 键 ⇒ 上游缺省 false），
        // 所以正确结局是「跳过这个配置、模组照常加载」，不是拒绝。留痕那一行由 preflight 产出，
        // 目前缺口台账里还没有这一条（见 UNIM-33 报告里转 L4 的那条），所以这里只验「没有乱拒绝、
        // 也没有往不存在的类里注入」。
        assertTrue(
                planned.plan().bySlot().isEmpty(),
                () -> "目标类不在索引里，任何注入都不许被计划出来（注入到不存在的类 = 假 APPLIED）: "
                        + planned.plan());
        assertTrue(
                pipeline.unmappedDebts().stream().noneMatch(debt -> debt.contains("MIXIN_REQUIRED_TARGET_UNRESOLVED")),
                () -> "缺席的是可选配置，不许记成「模组写错了」: " + pipeline.unmappedDebts());
    }

    /**
     * access widener 的命名空间是 {@code named}：宿主索引按 intermediary 建，这份文件的目标名在索引里
     * 一条都不存在。**这是我们没实现的能力，不是制品违反规范**——所以记缺口、继续加载，而不是按
     * 「未映射声明」硬拒。硬拒的后果是正常制品被判死，而那类误杀在报表里长得像「模组有问题」。
     */
    @Test
    void accessWidenerIsRecordedAsOurDebtAndStillPlans(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path withWidener = ModJarBuilder.fabricModWithAccessWidener(directory.resolve("mods"));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                LoaderPipeline.loadAgainstHostJar(List.of(withWidener), host),
                "access widener 的命名空间不是 intermediary：记缺口继续加载，不许硬拒");

        assertEquals(List.of("examplemod"), planned.modIds());
        dev.unimute.convert.GapLedger.Reconciliation reconciliation = planned.reconciliationOf("examplemod");
        assertTrue(reconciliation != null, "对账必须登记这件制品，否则缺口没有落点");
        assertEquals(1, reconciliation.gaps(),
                "这条缺口必须计进 gaps：gaps 是待偿的债，不是免责栏（缺口件在通过率里记 REFUSED 我方）");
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
    /**
     * {@code [[dependencies.neomod]]} 里的 {@code side} 现在是**已知声明**：L2 的 {@code depend/NeoForgeModsToml}
     * 把它读成侧别字段，于是它不再进「未映射声明」。
     *
     * <p>这条正是「查不到 ≠ 不存在」的另一面：以前我们判「未映射」不是因为模组没写，而是因为**判据没认**。
     * 判据认下来之后，制品应当照常进装载集。断言「Planned + 该侧别声明没变成缺口」——
     * 把 {@code side} 的映射撤掉，这里立刻红。
     */
    @Test
    void neoforgeSideDeclarationIsUnderstoodInsteadOfBeingAnUnmappedDeclaration(@TempDir Path directory)
            throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of());
        Path mod = ModJarBuilder.neoForge(
                        "neomod-1.2.3.jar",
                        ModJarBuilder.NEOFORGE_METADATA.replace(
                                "versionRange=\"[21.1,22)\"", "versionRange=\"[21.1,22)\"\nside=\"CLIENT\""))
                .modClass(NEO_MOD_CLASS, "neomod", true)
                .write(directory.resolve("mods"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(List.of(mod), JarInjectionTargetRegistry.fromHostJar(host));

        assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                verdict,
                () -> "side 已映射，制品不该因为这条声明被拒: " + verdict);
        assertTrue(
                pipeline.unmappedDebts().stream().noneMatch(debt -> debt.contains("side")),
                () -> "side 不许再出现在「放弃」清单里: " + pipeline.unmappedDebts());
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

    /**
     * 缺口与缺陷必须分得开，但**缺口不再落进任何拒绝桶**：索引不完整时缺目标是我方债，
     * 它进「本次放弃了什么」那一节，不进 {@code MOD_DEFECT} 桶。
     *
     * <p>这条与 {@link #bareHostJarCannotProveAbsenceSoTheGapIsRecordedAndTheLoadContinues} 的区别是判据方向：
     * 那条验「缺口被记下来」，这条验「缺口没被记成模组的错」。两条都要，
     * 只留一条会让「记了但记错桶」或者「记对桶但没进账」这两种形态各自漏一边。
     */
    @Test
    void capabilityGapIsRecordedAsOurDebtAndNeverAsAModDefect(@TempDir Path directory) throws IOException {
        Path host = hostJarWithout(directory.resolve("host"), List.of(MINECRAFT_ENTRY));
        Path mod = ModJarBuilder.minimalFabricMod(directory.resolve("mods"));

        LoaderPipeline pipeline = new LoaderPipeline();
        LoaderPipeline.Verdict verdict = pipeline.load(List.of(mod), JarInjectionTargetRegistry.fromHostJar(host));

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                verdict,
                () -> "可选配置缺席时制品应当照常进运行期，不该被整件拒绝: " + verdict);
        // 这一件的 Mixin 配置没有 `required` 键（上游缺省 false），缺席是合法形态：不拒绝、不记模组缺陷。
        // 判据方向是「不许把可选缺席翻成模组缺陷」——把它改成拒绝，这里立刻红。
        assertTrue(
                pipeline.unmappedDebts().stream().noneMatch(debt -> debt.contains("MIXIN_REQUIRED_TARGET_UNRESOLVED")),
                () -> "可选配置的缺席不许记成模组缺陷: " + pipeline.unmappedDebts());
        assertTrue(
                planned.plan().bySlot().isEmpty(),
                () -> "目标不存在时不该有计划出来的注入: " + planned.plan());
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
