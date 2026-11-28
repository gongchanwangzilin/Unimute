package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * 统计口径（监测项 M6）：能力缺口与真实加载器缺陷分开计数。
 *
 * <p>关键不变量由四条混合拒绝记录的可核对计数给出：缺口码即使 kind() 是 LOADER_DEFECT，
 * 也只进 CAPABILITY_GAP 桶，{@code count(LOADER_DEFECT)} 因此仍然是 1 而不是 2。
 */
class RefusalTallyTest {

    private static final String INVARIANT = "宿主注入目标必须是宿主类或其直接父类字节码中真实声明的方法";

    @Test
    void capabilityGapsAreNeverFoldedIntoLoaderDefects() {
        LoadRefusal gap = Refusals.capabilityGap(
                "mixin-preflight",
                INVARIANT,
                "CLS-005",
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(),
                "examplemod",
                "宿主类 test.host.Orphan 未声明 tick()V，直接父类 test.host.Missing 不在宿主索引内，继承推断只做一层");
        LoadRefusal unproven = unprovenLoaderDefect();
        LoadRefusal modDefect = modDefect();
        LoadRefusal conflict = conflict();

        assertEquals(FailureKind.LOADER_DEFECT, gap.kind(), "缺口码在归因上仍属加载器缺陷，这正是必须分开计数的原因");
        assertEquals(FailureClassifier.CODE_ATTRIBUTION_UNPROVEN, unproven.code());

        RefusalTally tally = RefusalTally.of(List.of(gap, unproven, modDefect, conflict));

        assertEquals(1, tally.count(RefusalTally.Bucket.CAPABILITY_GAP));
        assertEquals(1, tally.count(RefusalTally.Bucket.LOADER_DEFECT), "缺口不得并入加载器缺陷计数");
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_DEFECT));
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_CONFLICT));
        assertEquals(4, tally.total());
        assertEquals(List.of(gap), tally.in(RefusalTally.Bucket.CAPABILITY_GAP));
        assertEquals(List.of(unproven), tally.in(RefusalTally.Bucket.LOADER_DEFECT));
    }

    @Test
    void bucketAndCodeOrderingIsFixed() {
        RefusalTally tally = RefusalTally.of(
                List.of(conflict(), modDefect(), unprovenLoaderDefect(), gap()));

        Map<RefusalTally.Bucket, Integer> buckets = tally.byBucket();
        assertEquals(List.of(RefusalTally.Bucket.values()), new ArrayList<>(buckets.keySet()));

        int sum = 0;
        for (int count : buckets.values()) {
            sum += count;
        }
        assertEquals(tally.total(), sum, "total() 必须等于各桶之和");

        List<String> codes = new ArrayList<>(tally.byCode().keySet());
        List<String> sorted = new ArrayList<>(new TreeMap<>(tally.byCode()).keySet());
        assertEquals(sorted, codes, "byCode 必须按码升序，顺序不依赖输入顺序");
        assertEquals(4, tally.byCode().size());
        assertTrue(tally.byCode().values().stream().allMatch(count -> count == 1));
    }

    @Test
    void emptyInputCountsZeroWithoutThrowing() {
        RefusalTally tally = RefusalTally.of(List.of());

        assertEquals(0, tally.total());
        assertTrue(tally.byCode().isEmpty());
        for (RefusalTally.Bucket bucket : RefusalTally.Bucket.values()) {
            assertEquals(0, tally.count(bucket));
            assertEquals(List.of(), tally.in(bucket));
        }
        assertEquals(RefusalTally.Bucket.values().length, tally.byBucket().size());
        assertTrue(tally.byBucket().values().stream().allMatch(count -> count == 0));
    }

    @Test
    void sameCodeCountsAccumulate() {
        RefusalTally tally = RefusalTally.of(List.of(gap(), gap(), modDefect()));

        assertEquals(2, tally.count(RefusalTally.Bucket.CAPABILITY_GAP));
        assertEquals(
                2,
                tally.byCode().get(CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code()));
        assertEquals(3, tally.total());
    }

    @Test
    void nonCapabilityCodesFallToTheirFailureKindBucket() {
        assertTrue(CapabilityGapCodes.isCapabilityGap(
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code()));
        assertFalse(CapabilityGapCodes.isCapabilityGap(modDefect().code()));

        RefusalTally tally = RefusalTally.of(List.of(modDefect(), conflict(), unprovenLoaderDefect()));

        assertEquals(0, tally.count(RefusalTally.Bucket.CAPABILITY_GAP));
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_DEFECT));
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_CONFLICT));
        assertEquals(1, tally.count(RefusalTally.Bucket.LOADER_DEFECT));
    }

    private static LoadRefusal gap() {
        return Refusals.capabilityGap(
                "mixin-preflight",
                INVARIANT,
                "CLS-005",
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(),
                "examplemod",
                "宿主类 test.host.Orphan 未声明 tick()V，直接父类 test.host.Missing 不在宿主索引内，继承推断只做一层");
    }

    /** 真实加载器缺陷：证据不足以定责，走 CLS-004 残余分支产出 ATTRIBUTION_UNPROVEN。 */
    private static LoadRefusal unprovenLoaderDefect() {
        return Refusals.refuse(new FailureClassifier.Draft(
                "LOADER_INTERNAL_CHECK",
                "mixin-preflight",
                "CLS-004",
                "加载器不变量被破坏，但无法在不涉及该模组语义的情况下复现，证据不足按默认拒绝处理",
                new Attribution.LoaderInternal("mixin-preflight", "插槽代数完整性", false)));
    }

    private static LoadRefusal modDefect() {
        return Refusals.refuse(new FailureClassifier.Draft(
                "MOD_METADATA_INVALID",
                "examplemod",
                "CLS-006",
                "模组元数据缺少必需字段 version，缺陷位置在该制品内部，无法完整转换即拒绝",
                new Attribution.SingleModArtifact(
                        "examplemod", "fabric.mod.json schema", List.of("fabric.mod.json#/version"))));
    }

    private static LoadRefusal conflict() {
        Attribution.ConflictWitness witness =
                new Attribution.ConflictWitness(List.of("modalpha", "modbeta"), Map.of("modalpha", true, "modbeta", true));
        LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                "MIXIN_SLOT_EXCLUSIVE_CONFLICT",
                "modalpha,modbeta",
                "CLS-001",
                "插槽 net.minecraft.client.MinecraftClient#tick()V 被两个模组以排他策略占用，单独存在时均通过",
                witness));
        assertInstanceOf(Attribution.ConflictWitness.class, refusal.attribution());
        return refusal;
    }
}
