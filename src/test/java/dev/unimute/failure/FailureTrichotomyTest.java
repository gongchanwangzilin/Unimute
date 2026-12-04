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

        // 归因在传递中不许丢：内层解析码是已登记的能力缺口时，外层拒绝必须**用内层码**说话。
        // 曾经的做法是拍平成 MIXIN_REQUIRED_TARGET_UNRESOLVED + 单制品归因，于是「我们不认识这个成员」
        // 被记成「模组声明落空」——同一件事两处结论相反。
        assertEquals(
                FailureKind.LOADER_DEFECT,
                refusal.kind(),
                "required=true 的目标解析不了，是我们解析能力的边界，不是模组写错");
        assertEquals(
                "MIXIN_TARGET_MEMBER_NOT_PROVEN",
                refusal.code(),
                "夹具注册表没表态视野完整（coverage=UNKNOWN），成员缺失就只能是「我们没证」；"
                        + "这种情况下记 MIXIN_TARGET_MEMBER_UNRESOLVED 等于替我们的视野缺口找替罪羊");
        assertEquals("CLS-005", refusal.clause());
        assertEquals(
                RefusalTally.Bucket.CAPABILITY_GAP,
                RefusalTally.bucketOf(refusal),
                "行头与 tally 都必须把它算成我们的债");
        assertTrue(
                refusal.detail().contains("MinecraftClient#tick"),
                "detail 仍要带出解析不到的那一个目标，否则复核者回不到声明处: " + refusal.detail());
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

    /**
     * 与上一条同夹具、同一条流水线，唯一变量是视野证据：coverage=COMPLETE 时同一个缺失必须记成可复查的否定。
     *
     * <p>两条用例缺一条，判据就退化成常量——只做「视野不全 ⇒ 记我们」那一条，`MIXIN_TARGET_MEMBER_UNRESOLVED`
     * 会变成永远产不出来的码，报表上看起来分类在工作，实际只有一档。
     */
    @Test
    void unresolvedAttributionWhenCoverageIsComplete(@TempDir Path directory) throws IOException {
        Path jar = ModJarBuilder.minimalFabricMod(directory);
        InjectionTargetRegistry completeView = new InjectionTargetRegistry() {
            @Override
            public ClassCoverage classCoverage(String targetClass) {
                return ClassCoverage.COMPLETE;
            }

            @Override
            public Resolution resolve(String targetClass, String member) {
                String slot = targetClass + "#" + member;
                return new Resolution.Unresolved(Refusals.capabilityGap(
                        "mixin-preflight",
                        "夹具注册表：视野完整时成员缺失是可复查的否定",
                        "CLS-005",
                        CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(),
                        slot,
                        "夹具注册表：视野完整，宿主里确实没有 " + slot,
                        new ViewEvidence(ViewEvidence.Completeness.COMPLETE, 3, "class-directory")));
            }
        };

        LoadRefusal refusal = Pipeline.refusalOf(Pipeline.convertAndPreflight(jar, completeView));

        assertEquals(
                "MIXIN_TARGET_MEMBER_UNRESOLVED",
                refusal.code(),
                "视野完整时这条否定有证据，必须原样带出内层码，不许降级成 NOT_PROVEN");
        // 这一条只钉码：视野完整时两档必须走出不同的码。kind 另记一笔已知不一致（见本批交付说明），
        // 那一条属 failure/** 的产出点，不在本层的写权限内，不许在这条用例里把错的形态钉成规格。
        assertTrue(
                refusal.detail().contains("MinecraftClient#tick"),
                "detail 仍要带出解析不到的那一个目标: " + refusal.detail());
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
