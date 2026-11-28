package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.failure.FailureKind;
import dev.unimute.ir.UmIr;
import dev.unimute.preflight.MixinPreflight;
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
        assertEquals(FailureKind.LOADER_DEFECT, refused.refusals().get(0).kind());
        assertEquals("MIXIN_TARGET_CLASS_UNRESOLVED", refused.refusals().get(0).code());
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

    /** 宿主 jar：包含 MinecraftClient（可选包含 tick 方法），用来区分“类缺失”与“成员缺失”。 */
    private static Path hostJarWithout(Path directory, List<String> omittedEntries) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put(MINECRAFT_ENTRY, ModJarBuilder.classBytes("net.minecraft.client.MinecraftClient"));
        omittedEntries.forEach(entries::remove);
        return ModJarBuilder.write(directory, "host.jar", entries);
    }
}
