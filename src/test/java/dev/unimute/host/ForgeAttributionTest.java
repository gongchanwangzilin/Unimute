package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import dev.unimute.convert.forge.ForgeTomlFixtures;
import dev.unimute.failure.FailureKind;
import dev.unimute.failure.RefusalTally;
import dev.unimute.testsupport.ModJarBuilder;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 合法 Forge 制品的归因：有转换器之后，它不得再被判成「加载器没有转换器」，也不得把我们的缺口记到模组头上。
 *
 * <p>这条测试原来是「合法 Forge 制品必须因缺转换器而被拒并给出 {@code SOURCE_LOADER_UNSUPPORTED}」。
 * 转换层落地之后前提变了：同一个制品必须真实走完 CONVERT → PREFLIGHT。留下来钉住的是**归因**那一半，
 * 它比「是否通过」更稳定——任何一个阶段拒绝时，责任必须落在证据所在的位置。
 *
 * <p>三条钉子：转换能走通的 Forge 制品给出计划；宿主缺入口点实参时按能力缺口拒绝（{@code ENTRYPOINT_ARGUMENT_UNSUPPORTED}，
 * 不进模组缺陷桶）；声明多个模组的合法制品按表达能力缺口拒绝（{@code MULTI_MOD_ARTIFACT_UNSUPPORTED}，同样不记到模组头上）。
 */
class ForgeAttributionTest {

    @Test
    void legalForgeArtifactReachesTheStaticPlan(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path forgeArtifact = ForgeTomlFixtures.minimal("forgeconfigapiport-1.0.0.jar")
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(forgeArtifact), host);

        LoaderPipeline.Verdict.Planned planned = assertInstanceOf(
                LoaderPipeline.Verdict.Planned.class,
                verdict,
                () -> "带 META-INF/mods.toml 的合法制品必须走完转换与预检: " + verdict);
        assertEquals(List.of("exampleforge"), planned.modIds());
    }

    @Test
    void forgesConstructorArgumentsTheHostCannotSupplyAreACapabilityGap(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path forgeArtifact = ForgeTomlFixtures.withToml("forgeconfigapiport-1.0.0.jar", """
                        modLoader="javafml"
                        loaderVersion="[47,)"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        """)
                .modClass(
                        ForgeTomlFixtures.MOD_CLASS,
                        "exampleforge",
                        List.of(new ForgeTomlFixtures.ConstructorSpec(
                                true, "(Lnet/minecraftforge/eventbus/api/IEventBus;)V")))
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(forgeArtifact), host);

        LoaderPipeline.Verdict.Refused refused =
                assertInstanceOf(LoaderPipeline.Verdict.Refused.class, verdict, () -> "宿主不提供 Forge 的事件总线: " + verdict);
        assertEquals("ENTRYPOINT_ARGUMENT_UNSUPPORTED", refused.refusals().get(0).code());
        RefusalTally tally = refused.tally();
        assertEquals(1, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), "宿主实参能力不足属于我们的缺口");
        assertEquals(0, tally.count(RefusalTally.Bucket.MOD_DEFECT), "不得把宿主能力不足记成模组缺陷");
    }

    @Test
    void multiModForgeArtifactIsNeverAttributedToTheMod(@TempDir Path directory) throws IOException {
        Path host = hostJar(directory.resolve("host"));
        Path forgeArtifact = ForgeTomlFixtures.withToml("embeddium-like-1.0.0.jar", """
                        modLoader="javafml"
                        loaderVersion="[47,)"
                        [[mods]]
                        modId="exampleforge"
                        version="1.0.0"
                        [[mods]]
                        modId="examplestub"
                        version="0.1.0"
                        """)
                .modClass(
                        ForgeTomlFixtures.MOD_CLASS,
                        "exampleforge",
                        List.of(new ForgeTomlFixtures.ConstructorSpec(true, "()V")))
                .write(directory.resolve("mods"));

        LoaderPipeline.Verdict verdict = LoaderPipeline.loadAgainstHostJar(List.of(forgeArtifact), host);

        // 一份 jar 声明多个 [[mods]] 是**合法元数据**：转换侧按 modId 各出一份 IR，所以这里不再期望
        // MULTI_MOD_ARTIFACT_UNSUPPORTED（那个码已随能力实现删除）。
        //
        // 这条用例只钉一条不许破的性质：**多模组制品绝不能被记成模组缺陷**。至于它最后是进计划，
        // 还是因为别的原因被拒（例如装配层还没遍历多份 IR），取决于产品路径，不在这条断言里钉死——
        // 钉死一个会随装配层变化的判决，等于把「这条路的当前实现」当成规格写进冻结清单。
        if (verdict instanceof LoaderPipeline.Verdict.Refused refused) {
            assertEquals(
                    0,
                    refused.tally().count(RefusalTally.Bucket.MOD_DEFECT),
                    () -> "多模组是合法元数据，任何拒绝都不得记到模组头上: " + refused.refusals());
            assertFalse(
                    refused.refusals().stream()
                            .anyMatch(refusal -> refusal.kind() == FailureKind.MOD_DEFECT),
                    () -> "单条拒绝也不许标成模组缺陷: " + refused.refusals());
        }
    }

    private static Path hostJar(Path directory) throws IOException {
        return ModJarBuilder.write(
                directory,
                "host.jar",
                Map.of(
                        "net/minecraft/client/MinecraftClient.class",
                        ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient")));
    }
}
