package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 残余分支的原因枚举：每种"证据不足"都必须被判定到唯一的原因上，
 * 且残余结论仍是 LOADER_DEFECT / ATTRIBUTION_UNPROVEN / CLS-004（CLS-004）。
 *
 * <p>断言落在可核对的事实上：原因枚举值、失败码、条款、residual 标注、拒绝理由里写出的原因名与实测证据。
 */
class ResidualReasonTest {

    private static final String SINGLE_MOD_CODE = "MOD_METADATA_INVALID";
    private static final String LOADER_CODE = "LOADER_PLAN_NOT_TOTAL";
    private static final String CONFLICT_CODE = "MIXIN_SLOT_EXCLUSIVE_CONFLICT";

    /** 每个原因配一组能触发它的 Draft；用例与"原因可达"检查共用这份样本，避免样本与断言漂移。 */
    private static final Map<ResidualReason, List<FailureClassifier.Draft>> SAMPLES = samples();

    @Test
    void missingArtifactLocationWhenSingleModEvidenceHasNoLocation() {
        for (FailureClassifier.Draft draft : SAMPLES.get(ResidualReason.MISSING_ARTIFACT_LOCATION)) {
            FailureClassifier.Classification result = FailureClassifier.classifyDetailed(draft);

            assertResidual(result, ResidualReason.MISSING_ARTIFACT_LOCATION);
            assertTrue(
                    result.refusal().detail().contains("locationsInModArtifact=[]"),
                    "拒绝理由必须写出实测的定位清单，实际为: " + result.refusal().detail());
        }
    }

    @Test
    void artifactIdentityIncompleteWhenModIdOrPlatformSpecIsBlank() {
        for (FailureClassifier.Draft draft : SAMPLES.get(ResidualReason.ARTIFACT_IDENTITY_INCOMPLETE)) {
            assertResidual(FailureClassifier.classifyDetailed(draft), ResidualReason.ARTIFACT_IDENTITY_INCOMPLETE);
        }
    }

    @Test
    void notReproducibleWhenInvariantCannotBeShownWithoutAnyMod() {
        for (FailureClassifier.Draft draft : SAMPLES.get(ResidualReason.NOT_REPRODUCIBLE)) {
            FailureClassifier.Classification result = FailureClassifier.classifyDetailed(draft);

            assertResidual(result, ResidualReason.NOT_REPRODUCIBLE);
            assertTrue(
                    result.refusal().detail().contains("reproducibleWithoutAnyMod=false"),
                    "拒绝理由必须写出复现性实测值，实际为: " + result.refusal().detail());
        }
    }

    @Test
    void invariantIncompleteWhenLoaderComponentOrInvariantIsBlank() {
        for (FailureClassifier.Draft draft : SAMPLES.get(ResidualReason.INVARIANT_INCOMPLETE)) {
            assertResidual(FailureClassifier.classifyDetailed(draft), ResidualReason.INVARIANT_INCOMPLETE);
        }
    }

    @Test
    void conflictSetTooSmallWhenFewerThanTwoMembersOrDuplicated() {
        for (FailureClassifier.Draft draft : SAMPLES.get(ResidualReason.CONFLICT_SET_TOO_SMALL)) {
            assertResidual(FailureClassifier.classifyDetailed(draft), ResidualReason.CONFLICT_SET_TOO_SMALL);
        }
    }

    @Test
    void duplicateMemberIsNotAConflictEvenWithTwoDistinctMods() {
        FailureClassifier.Draft duplicated = conflict(
                List.of("modalpha", "modbeta", "modbeta"), Map.of("modalpha", true, "modbeta", true));

        FailureClassifier.Classification result = FailureClassifier.classifyDetailed(duplicated);

        assertResidual(result, ResidualReason.CONFLICT_SET_TOO_SMALL);
        assertTrue(
                result.refusal().detail().contains("去重后成员=[modalpha, modbeta]"),
                "拒绝理由必须写出去重后的成员，实际为: " + result.refusal().detail());
    }

    @Test
    void conflictSingletonNotPassingWhenVerdictFailsOrIsMissing() {
        for (FailureClassifier.Draft draft : SAMPLES.get(ResidualReason.CONFLICT_SINGLETON_NOT_PASSING)) {
            assertResidual(FailureClassifier.classifyDetailed(draft), ResidualReason.CONFLICT_SINGLETON_NOT_PASSING);
        }
    }

    @Test
    void decisiveEvidenceYieldsNoResidualReason() {
        List<FailureClassifier.Draft> decisiveDrafts = List.of(
                loader("planner", "计划必须是全函数", true),
                singleMod("examplemod", "fabric.mod.json schema", List.of("fabric.mod.json#/version")),
                conflict(List.of("modalpha", "modbeta"), Map.of("modalpha", true, "modbeta", true)));

        for (FailureClassifier.Draft draft : decisiveDrafts) {
            FailureClassifier.Classification result = FailureClassifier.classifyDetailed(draft);
            LoadRefusal refusal = result.refusal();

            assertEquals(Optional.empty(), result.reason(), "足以定责时不得挂残余原因");
            assertTrue(result.decisive(), "足以定责时 decisive() 必须为真");
            assertFalse(refusal.residualAttribution(), "足以定责时不得标注 residual");
            assertEquals(draft.code(), refusal.code(), "定责时失败码必须原样保留，不得被残余码覆盖");
            assertEquals(draft.clause(), refusal.clause(), "定责时条款必须原样保留");
            assertEquals(draft.attribution(), refusal.attribution(), "定责时必须原样保留证据");
        }
    }

    @Test
    void classifyAgreesWithClassifyDetailed() {
        List<FailureClassifier.Draft> all = new ArrayList<>();
        SAMPLES.values().forEach(all::addAll);
        all.add(loader("planner", "计划必须是全函数", true));
        all.add(singleMod("examplemod", "fabric.mod.json schema", List.of("fabric.mod.json#/version")));
        all.add(conflict(List.of("modalpha", "modbeta"), Map.of("modalpha", true, "modbeta", true)));

        for (FailureClassifier.Draft draft : all) {
            assertEquals(
                    FailureClassifier.classifyDetailed(draft).refusal(),
                    FailureClassifier.classify(draft),
                    "classify 必须委托 classifyDetailed，两者结论不得分叉");
        }
    }

    @Test
    void everyResidualReasonIsReachable() {
        Set<ResidualReason> produced = EnumSet.noneOf(ResidualReason.class);
        for (List<FailureClassifier.Draft> drafts : SAMPLES.values()) {
            for (FailureClassifier.Draft draft : drafts) {
                produced.add(FailureClassifier.classifyDetailed(draft).reason().orElseThrow(
                        () -> new AssertionError("样本必须是残余样本: " + draft.code())));
            }
        }

        assertEquals(EnumSet.allOf(ResidualReason.class), produced, "每个原因都必须有可达的判定条件，不允许死枚举值");
        assertEquals(SAMPLES.keySet(), produced, "样本表必须覆盖全部原因，否则新增原因会悄悄失去用例");
    }

    @Test
    void classificationRejectsContradictoryResidualAnnotation() {
        LoadRefusal decisive = FailureClassifier.classify(
                loader("planner", "计划必须是全函数", true));
        LoadRefusal residual = FailureClassifier.classify(
                loader("planner", "计划必须是全函数", false));

        assertThrows(
                IllegalArgumentException.class,
                () -> new FailureClassifier.Classification(decisive, Optional.of(ResidualReason.NOT_REPRODUCIBLE)),
                "定责结果不得挂残余原因");
        assertThrows(
                IllegalArgumentException.class,
                () -> new FailureClassifier.Classification(residual, Optional.empty()),
                "残余结果必须说明原因，否则又退回第一轮的笼统标记");
    }

    private static void assertResidual(FailureClassifier.Classification result, ResidualReason expected) {
        LoadRefusal refusal = result.refusal();

        assertEquals(Optional.of(expected), result.reason(), "残余原因判定错误，实际理由: " + refusal.detail());
        assertFalse(result.decisive());
        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "证据不足一律归加载器缺陷（CLS-004）");
        assertEquals(FailureClassifier.CODE_ATTRIBUTION_UNPROVEN, refusal.code());
        assertEquals("CLS-004", refusal.clause());
        assertTrue(refusal.residualAttribution(), "残余分支必须显式标注 residual");
        assertTrue(refusal.detail().contains(expected.name()), "拒绝理由必须写出原因名，实际为: " + refusal.detail());
        assertTrue(
                refusal.detail().contains(expected.description()),
                "拒绝理由必须写出原因说明，实际为: " + refusal.detail());
    }

    private static Map<ResidualReason, List<FailureClassifier.Draft>> samples() {
        Map<ResidualReason, List<FailureClassifier.Draft>> samples = new LinkedHashMap<>();
        samples.put(
                ResidualReason.MISSING_ARTIFACT_LOCATION,
                List.of(singleMod("examplemod", "fabric.mod.json schema", List.of())));
        samples.put(
                ResidualReason.ARTIFACT_IDENTITY_INCOMPLETE,
                List.of(
                        singleMod("", "fabric.mod.json schema", List.of("fabric.mod.json#/version")),
                        singleMod("examplemod", " ", List.of("fabric.mod.json#/version"))));
        samples.put(ResidualReason.NOT_REPRODUCIBLE, List.of(loader("planner", "计划必须是全函数", false)));
        samples.put(
                ResidualReason.INVARIANT_INCOMPLETE,
                List.of(loader("planner", " ", true), loader(" ", "计划必须是全函数", true)));
        samples.put(
                ResidualReason.CONFLICT_SET_TOO_SMALL,
                List.of(
                        conflict(List.of("modalpha"), Map.of("modalpha", true)),
                        conflict(List.of("modalpha", "modalpha"), Map.of("modalpha", true))));
        samples.put(
                ResidualReason.CONFLICT_SINGLETON_NOT_PASSING,
                List.of(
                        conflict(List.of("modalpha", "modbeta"), Map.of("modalpha", true, "modbeta", false)),
                        conflict(List.of("modalpha", "modbeta"), Map.of("modalpha", true))));
        return Map.copyOf(samples);
    }

    private static FailureClassifier.Draft loader(String component, String invariant, boolean reproducible) {
        return new FailureClassifier.Draft(
                LOADER_CODE,
                "loader",
                "CLS-001",
                "加载器计划不覆盖全部输入形态，需要判定责任方",
                new Attribution.LoaderInternal(component, invariant, reproducible));
    }

    private static FailureClassifier.Draft singleMod(String modId, String platformSpec, List<String> locations) {
        return new FailureClassifier.Draft(
                SINGLE_MOD_CODE,
                "examplemod",
                "CLS-001",
                "模组元数据不满足平台规范，需要判定缺陷位置",
                new Attribution.SingleModArtifact(modId, platformSpec, locations));
    }

    private static FailureClassifier.Draft conflict(List<String> members, Map<String, Boolean> verdicts) {
        return new FailureClassifier.Draft(
                CONFLICT_CODE,
                String.join(",", members),
                "CLS-001",
                "两个模组争用同一排他插槽，需要判定冲突见证是否成立",
                new Attribution.ConflictWitness(members, verdicts));
    }
}
