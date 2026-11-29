package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 行头的桶名必须等于 tally 里那一栏——这条是「归因在传递中丢失」那类形态的总闸。
 *
 * <p>实测过的两次事故都长这样：<b>计数一致、结论相反</b>。
 *
 * <ul>
 *   <li>`create` 那次：行头 75 条全是 {@code LOADER_DEFECT/MIXIN_TARGET_*}，tally 却是
 *       {@code CAPABILITY_GAP=75}。数字对得上，所以没人怀疑；桶名不同，所以报表把 75 笔我们的债
 *       读成了 75 个模组缺陷。</li>
 *   <li>`MixinPreflight` 那次：内层码是能力缺口，外层码被拍平成 {@code MIXIN_REQUIRED_TARGET_UNRESOLVED}，
 *       桶跟着外层码走，缺口变成模组缺陷。</li>
 * </ul>
 *
 * <p>所以判据不是「这条码该进哪个桶」（那要靠人判），而是**同一条拒绝在两处必须得到同一个答案**。
 * 这条用例不改任何生产判据，只禁止两处各自推导。
 */
class RefusalHeaderConsistencyTest {

    /** 已登记的能力缺口码：行头与 tally 都必须说 {@code CAPABILITY_GAP}。 */
    @Test
    void capabilityGapCodesAreNamedCapabilityGapInBothPlaces() {
        for (String code : CapabilityGapCodes.all()) {
            LoadRefusal refusal = Refusals.capabilityGap(
                    "test-component", "测试不变量：该类失败属我方未实现", "CLS-005", code, "examplemod", "测试用的一条缺口理由，长度必须过十六字符的下限");
            assertHeaderMatchesTally(refusal, RefusalTally.Bucket.CAPABILITY_GAP);
        }
    }

    /** 制品侧缺陷：行头与 tally 都必须说 {@code MOD_DEFECT}。 */
    @Test
    void modDefectIsNamedModDefectInBothPlaces() {
        LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                "MOD_METADATA_MISSING",
                "examplemod",
                "CLS-006",
                "制品缺少 fabric.mod.json / mods.toml 里任何一份元数据",
                new Attribution.SingleModArtifact("examplemod.jar", "元数据必须存在", List.of("fabric.mod.json"))));
        assertHeaderMatchesTally(refusal, RefusalTally.Bucket.MOD_DEFECT);
    }

    /** 一个未登记的码即使语义上像缺口，也只许按 kind 落桶——两处仍然必须一致。 */
    @Test
    void unregisteredCodeFallsBackToKindInBothPlaces() {
        LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                "SOME_UNREGISTERED_GAP",
                "examplemod",
                "CLS-005",
                "这个码没有登记进能力缺口表，只能按归因形态落桶",
                new Attribution.LoaderInternal("test-component", "未登记码必须可见地落错桶", true)));
        assertHeaderMatchesTally(refusal, RefusalTally.Bucket.LOADER_DEFECT);
        assertTrue(
                !refusal.toString().startsWith("CAPABILITY_GAP"),
                "未登记的码不许以能力缺口自居，实际: " + refusal);
    }

    private static void assertHeaderMatchesTally(LoadRefusal refusal, RefusalTally.Bucket expected) {
        String header = refusal.toString().substring(0, refusal.toString().indexOf('/'));
        Map<RefusalTally.Bucket, Integer> counts = RefusalTally.of(List.of(refusal)).byBucket();
        assertEquals(
                expected.name(),
                header,
                "行头桶名与预期不一致: " + refusal);
        assertEquals(
                1,
                counts.getOrDefault(expected, 0),
                "tally 必须把这条拒绝记在同一个桶里，实际: " + counts);
        assertEquals(1, RefusalTally.of(List.of(refusal)).total(), "一条拒绝在 tally 里只能计一次");
    }
}
