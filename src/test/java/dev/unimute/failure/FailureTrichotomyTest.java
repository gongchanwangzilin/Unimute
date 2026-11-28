package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.preflight.InjectionTargetRegistry;
import dev.unimute.testsupport.IrFixtures;
import dev.unimute.testsupport.ModJarBuilder;
import dev.unimute.testsupport.Pipeline;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 三分法：每个标签各由一条真实流水线路径产出，且标签与证据形态一一对应（CLS-001、CLS-004）。 */
class FailureTrichotomyTest {

    @Test
    void loaderDefectWhenInjectionTargetIsMissing(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory);
        InjectionTargetRegistry emptyRegistry = IrFixtures.registryContaining(Set.of());

        LoadRefusal refusal = Pipeline.refusalOf(Pipeline.convertAndPreflight(jar, emptyRegistry));

        assertEquals(FailureKind.MOD_DEFECT, refusal.kind(), "required=true 的注入目标缺失是模组声明落空");
        assertEquals("MIXIN_REQUIRED_TARGET_UNRESOLVED", refusal.code());
        assertEquals("CLS-005", refusal.clause());
        assertTrue(refusal.detail().contains("MIXIN_TARGET_MEMBER_UNRESOLVED"), "detail 保留具体解析码");
        assertTrue(refusal.attribution() instanceof Attribution.SingleModArtifact);
        assertFalse(refusal.residualAttribution());
    }

    @Test
    void modDefectWhenSingleArtifactViolatesPlatformSpec(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.fabricModMissingVersion(directory);
        InjectionTargetRegistry registry =
                IrFixtures.registryContaining(IrFixtures.slot(IrFixtures.MINECRAFT, IrFixtures.TICK));

        LoadRefusal refusal = Pipeline.refusalOf(Pipeline.convertAndPreflight(jar, registry));

        assertEquals(FailureKind.MOD_DEFECT, refusal.kind());
        assertEquals("MOD_METADATA_MISSING_FIELD", refusal.code());
        Attribution.SingleModArtifact artifact = (Attribution.SingleModArtifact) refusal.attribution();
        assertTrue(artifact.locationsInModArtifact().stream().anyMatch(location -> location.contains("#/version")));
        assertTrue(artifact.platformSpec().contains("fabric.mod.json"));
    }

    @Test
    void modConflictWhenTwoIndividuallyValidModsClaimSameExclusiveSlot(@TempDir Path directory) throws IOException {
        Path first = ModJarBuilder.minimalFabricMod(directory);
        Path second = ModJarBuilder.otherMod(directory);
        InjectionTargetRegistry registry =
                IrFixtures.registryContaining(IrFixtures.slot(IrFixtures.MINECRAFT, IrFixtures.TICK));

        assertEquals(
                Pipeline.Verdict.Accepted.class,
                Pipeline.convertAndPreflight(first, registry).getClass(),
                "第一个模组单独存在时必须通过预检");
        assertEquals(
                Pipeline.Verdict.Accepted.class,
                Pipeline.convertAndPreflight(second, registry).getClass(),
                "第二个模组单独存在时必须通过预检");

        LoadRefusal refusal = Pipeline.refusalOf(Pipeline.convertAndPreflight(List.of(first, second), registry));

        assertEquals(FailureKind.MOD_CONFLICT, refusal.kind());
        assertEquals("MIXIN_SLOT_EXCLUSIVE_CONFLICT", refusal.code());
        Attribution.ConflictWitness witness = (Attribution.ConflictWitness) refusal.attribution();
        assertEquals(List.of("examplemod", "othermod"), witness.minimalConflictSet());
        assertTrue(witness.singletonVerdicts().values().stream().allMatch(Boolean::booleanValue));
    }

    @Test
    void unprovenAttributionDefaultsToLoaderDefect() {
        LoadRefusal refusal = FailureClassifier.classify(new FailureClassifier.Draft(
                "SOMETHING_WENT_WRONG",
                "unknown",
                "CLS-001",
                "内存中出现了无法归因到任何模组的不一致状态，没有可用证据链",
                new Attribution.LoaderInternal("planner", "计划必须是全函数", false)));

        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertEquals(FailureClassifier.CODE_ATTRIBUTION_UNPROVEN, refusal.code());
        assertEquals("CLS-004", refusal.clause());
        assertTrue(refusal.residualAttribution());
    }

    @Test
    void conflictClaimWithoutWitnessDegradesToLoaderDefect() {
        Map<String, Boolean> verdicts = new LinkedHashMap<>();
        verdicts.put("modalpha", true);
        verdicts.put("modbeta", false);
        LoadRefusal refusal = FailureClassifier.classify(new FailureClassifier.Draft(
                "MIXIN_SLOT_EXCLUSIVE_CONFLICT",
                "modalpha,modbeta",
                "CLS-001",
                "声称两个模组冲突，但其中一方单独存在时并不通过，见证不成立",
                new Attribution.ConflictWitness(List.of("modalpha", "modbeta"), verdicts)));

        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertTrue(refusal.residualAttribution());
    }

    @Test
    void singleModConflictSetIsNotAConflict() {
        LoadRefusal refusal = FailureClassifier.classify(new FailureClassifier.Draft(
                "MIXIN_SLOT_EXCLUSIVE_CONFLICT",
                "modalpha",
                "CLS-001",
                "冲突集只有一个模组，不可能构成模组间冲突",
                new Attribution.ConflictWitness(List.of("modalpha"), Map.of("modalpha", true))));

        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind());
        assertTrue(refusal.residualAttribution());
    }

    @Test
    void kindIsBoundToOneEvidenceForm() {
        Attribution loaderInternal = new Attribution.LoaderInternal("preflight", "不变量", true);
        Attribution singleMod = new Attribution.SingleModArtifact("mod", "规范", List.of("fabric.mod.json"));
        Attribution conflict = new Attribution.ConflictWitness(List.of("a", "b"), Map.of("a", true, "b", true));

        assertEquals(FailureKind.LOADER_DEFECT, loaderInternal.kind());
        assertEquals(FailureKind.MOD_DEFECT, singleMod.kind());
        assertEquals(FailureKind.MOD_CONFLICT, conflict.kind());
        assertEquals(3, FailureKind.values().length, "三分法只能是三类，新增标签必须走契约变更");
    }

    @Test
    void refusalRejectsBlankReasonAndUnknownClause() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new LoadRefusal(
                        "CODE", "subject", "CLS-005", "太短", new Attribution.LoaderInternal("c", "i", true), false));
        assertThrows(
                IllegalArgumentException.class,
                () -> new LoadRefusal(
                        "CODE",
                        "subject",
                        "CLS-999",
                        "这是一条足够长的具体失败描述，但条款不存在",
                        new Attribution.LoaderInternal("c", "i", true),
                        false));
    }
}
