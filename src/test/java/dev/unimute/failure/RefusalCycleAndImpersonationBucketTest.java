package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 两个新码必须落进正确的桶，否则真实拒绝会消失在「其它」里。
 *
 * <p>{@code DEPENDENCY_CYCLE}（环依赖）与 {@code PROVIDES_IMPERSONATES}（provides 冒充别人真名）
 * 都已在 {@link Refusals} 登记。这里钉住的是**归类**：环依赖是模组自己写出的依赖形态，
 * 记 {@code MOD_DEFECT}；冒充是两件制品之间的重名，记 {@code MOD_CONFLICT}。
 * 两者都不是能力缺口——记成缺口等于把模组的问题记在我们的债上。
 */
class RefusalCycleAndImpersonationBucketTest {

    @Test
    void cycleCodeIsRegisteredAndBucketsAsModDefect() {
        LoadRefusal cycle = Refusals.refuse(new FailureClassifier.Draft(
                Refusals.DEPENDENCY_CYCLE,
                "alpha",
                "CLS-006",
                "必需依赖构成环：alpha → beta → alpha，没有任何一个模组能先加载",
                new Attribution.SingleModArtifact("alpha", "REQUIRED 依赖环", List.of("dependencies#alpha"))));

        assertEquals(FailureKind.MOD_DEFECT, cycle.kind(), "环依赖是模组写出来的依赖形态，归模组缺陷");
        assertEquals(
                RefusalTally.Bucket.MOD_DEFECT,
                RefusalTally.of(List.of(cycle)).bucketOf(cycle),
                "桶必须由码/kind 推出，不许落进「其它」");
        assertFalse(
                CapabilityGapCodes.isCapabilityGap(Refusals.DEPENDENCY_CYCLE),
                "环依赖不是我们的能力缺口：记成缺口会把模组的问题记到我们的债上");
    }

    @Test
    void impersonationCodeIsRegisteredAndBucketsAsModConflict() {
        LoadRefusal impersonation = Refusals.refuse(new FailureClassifier.Draft(
                Refusals.PROVIDES_IMPERSONATES,
                "fakefabric -> fabric",
                "CLS-006",
                "制品 fakefabric 声明 provides \"fabric\"，而本次加载里另有一件制品的真实 modId 就是 \"fabric\"",
                new Attribution.ConflictWitness(
                        List.of("fakefabric", "fabric"), Map.of("fakefabric", true, "fabric", true))));

        assertEquals(FailureKind.MOD_CONFLICT, impersonation.kind(), "冒充是两件制品之间的重名，归模组冲突");
        assertEquals(
                RefusalTally.Bucket.MOD_CONFLICT,
                RefusalTally.of(List.of(impersonation)).bucketOf(impersonation),
                "重名必须进冲突桶，否则报表里看不见它");
        assertFalse(
                CapabilityGapCodes.isCapabilityGap(Refusals.PROVIDES_IMPERSONATES),
                "重名不是能力缺口");
    }

    @Test
    void bothCodesAreDistinctFromTheUnmappedCode() {
        assertTrue(
                !Refusals.DEPENDENCY_CYCLE.equals(Refusals.PROVIDES_IMPERSONATES),
                "两个码说的是两件事：一个是我们加载不了，一个是模组之间撞名");
    }
}
