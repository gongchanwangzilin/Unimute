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
 * 统计口径（监测项 M6）：能力缺口与真实加载器缺陷分开计数，且每条拒绝只进一个桶。
 *
 * <p>关键不变量由四条混合拒绝记录的可核对计数给出：缺口码即使 kind() 是 LOADER_DEFECT，
 * 也只进 CAPABILITY_GAP 桶，{@code count(LOADER_DEFECT)} 因此仍然是 1 而不是 2。
 *
 * <p>本轮把「多条件同时成立」的归属规则本身也锁住（口径文档 `docs/refusal-tally-rules.md`）：
 * 优先级 {@code CAPABILITY_GAP} → 其它按 {@code kind()}，一条记录只计一次，{@code total()} 恒等于条数。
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
    void skippedOptionalMixinsAreCountedOutsideEveryBucket() {
        RefusalTally tally = RefusalTally.of(List.of(modDefect()), 2);

        assertEquals(2, tally.planSkipped(), "计划级跳过（required=false 且目标类不在）必须独立计数");
        assertEquals(0, tally.injectionPointSkipped(), "两参重载只填计划级，注入点级必须是 0，不许把两者折在一起");
        assertEquals(1, tally.total(), "skipped 不得计入拒绝总数");
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_DEFECT));
        assertEquals(0, tally.count(RefusalTally.Bucket.CAPABILITY_GAP));
        assertEquals(Map.of(RefusalTally.Bucket.CAPABILITY_GAP, 0,
                        RefusalTally.Bucket.LOADER_DEFECT, 0,
                        RefusalTally.Bucket.MOD_DEFECT, 1,
                        RefusalTally.Bucket.MOD_CONFLICT, 0,
                        RefusalTally.Bucket.LOADER_SELF_DEFECT, 0),
                tally.byBucket(), "skipped 是独立统计量，不新增也不污染任何拒绝桶");
    }

    @Test
    void skippedSubjectCannotBeNegative() {
        org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> RefusalTally.of(List.of(), -1));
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

    /**
     * 规则本身（而不是当前结果）：{@link RefusalTally#bucketOf} 给每条记录恰好一个桶，
     * 混合语料做到「四桶之和 = 条数」「同一条记录在桶中恰好出现一次」「桶之并集 = 输入」，并含同码多条。
     */
    @Test
    void everyRefusalLandsInExactlyOneBucketOfAMixedCorpus() {
        LoadRefusal gapInherited = gap();
        LoadRefusal gapScope = scopeGap();
        LoadRefusal gapDuplicate = gap();
        LoadRefusal unproven = unprovenLoaderDefect();
        LoadRefusal modDefect = modDefect();
        LoadRefusal conflict = conflict();
        List<LoadRefusal> corpus =
                List.of(gapInherited, unproven, gapScope, modDefect, gapDuplicate, conflict);

        RefusalTally tally = RefusalTally.of(corpus);

        assertEquals(corpus.size(), tally.total(), "total() 必须等于输入条数，一条记录不得被计两次");
        int bucketSum = 0;
        for (RefusalTally.Bucket bucket : RefusalTally.Bucket.values()) {
            bucketSum += tally.count(bucket);
        }
        assertEquals(corpus.size(), bucketSum, "四桶计数之和必须等于输入条数");
        assertEquals(3, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), "同码两条也必须各计一次");
        assertEquals(1, tally.count(RefusalTally.Bucket.LOADER_DEFECT));
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_DEFECT));
        assertEquals(1, tally.count(RefusalTally.Bucket.MOD_CONFLICT));

        for (LoadRefusal refusal : corpus) {
            int occurrences = 0;
            for (RefusalTally.Bucket bucket : RefusalTally.Bucket.values()) {
                for (LoadRefusal inBucket : tally.in(bucket)) {
                    if (inBucket == refusal) {
                        occurrences++;
                    }
                }
            }
            assertEquals(1, occurrences, () -> "同一条拒绝记录必须在桶中出现且只出现一次: " + refusal);
            assertEquals(
                    RefusalTally.bucketOf(refusal),
                    bucketOfOccurrence(tally, refusal),
                    "桶归属必须由 bucketOf 唯一决定，不能由调用方另算一遍");
        }

        int byCodeSum = 0;
        for (int count : tally.byCode().values()) {
            byCodeSum += count;
        }
        assertEquals(tally.total(), byCodeSum, "byCode 各计数之和必须等于 total()");
        assertEquals(corpus.size(), unionOfBuckets(tally).size(), "四桶之并集必须逐条等于输入");
    }

    /**
     * 「表面上同时满足两个条件」的可构造输入：能力缺口码 + 非加载器缺陷的归因证据。
     *
     * <p>{@link FailureClassifier} 校验的是归因证据本身是否完整，不校验「码与 kind 是否同类」，
     * 因此 code 为缺口码、attribution 为 {@link Attribution.SingleModArtifact} 或
     * {@link Attribution.ConflictWitness} 的记录可以被构造出来：本用例先断言它确实构造得出来
     * （而不是"分类器拒绝这种组合，所以规则没必要"），再断言它只进缺口桶一次。
     * 若按 kind 再计一次，缺口数会渗进 {@link RefusalTally.Bucket#MOD_DEFECT} /
     * {@link RefusalTally.Bucket#MOD_CONFLICT}，且 {@code total()} 会大于记录条数。
     */
    @Test
    void capabilityGapCodeWinsEvenWhenAnotherBucketConditionAlsoHolds() {
        LoadRefusal gapWithLoaderKind = gap();
        LoadRefusal gapWithModDefectKind = Refusals.refuse(new FailureClassifier.Draft(
                CapabilityGapCodes.Code.MIXIN_TARGET_SCOPE_UNSUPPORTED.code(),
                "examplemod",
                "CLS-005",
                "构造器注入目标超出 v1 能力边界，同时归因证据指向单个制品内部",
                new Attribution.SingleModArtifact(
                        "examplemod", "mixin 选择器规范", List.of("examplemod.mixins.json#/mixins"))));
        LoadRefusal gapWithConflictKind = conflictAsCapabilityGap();

        assertEquals(FailureKind.LOADER_DEFECT, gapWithLoaderKind.kind());
        assertEquals(FailureKind.MOD_DEFECT, gapWithModDefectKind.kind(), "分类器不拒绝「缺口码 + 单制品归因」的组合");
        assertEquals(FailureKind.MOD_CONFLICT, gapWithConflictKind.kind(), "分类器不拒绝「缺口码 + 冲突见证」的组合");
        assertTrue(CapabilityGapCodes.isCapabilityGap(gapWithModDefectKind.code()));
        assertTrue(CapabilityGapCodes.isCapabilityGap(gapWithConflictKind.code()));

        RefusalTally tally =
                RefusalTally.of(List.of(gapWithLoaderKind, gapWithModDefectKind, gapWithConflictKind));

        assertEquals(3, tally.count(RefusalTally.Bucket.CAPABILITY_GAP), "缺口码优先于一切 kind");
        assertEquals(0, tally.count(RefusalTally.Bucket.LOADER_DEFECT), "缺口不得渗进加载器缺陷计数");
        assertEquals(0, tally.count(RefusalTally.Bucket.MOD_DEFECT), "缺口不得渗进模组缺陷计数");
        assertEquals(0, tally.count(RefusalTally.Bucket.MOD_CONFLICT), "缺口不得渗进冲突计数");
        assertEquals(3, tally.total(), "三条记录就是三，不得因为两个条件成立而变成六");
        assertEquals(3, tally.in(RefusalTally.Bucket.CAPABILITY_GAP).size());
        assertEquals(0, tally.in(RefusalTally.Bucket.MOD_CONFLICT).size());
    }

    /**
     * 未登记的码按 kind 落桶——这正是「新码必须登记进 {@link CapabilityGapCodes}」的代价：
     * 登记表是唯一入口，漏登记会让缺口静默落进缺陷桶，所以码表自检测试必须存在。
     */
    @Test
    void unregisteredCodeFallsToItsKindBucket() {
        LoadRefusal modDefect = modDefect();

        assertFalse(CapabilityGapCodes.isCapabilityGap(modDefect.code()));
        assertEquals(RefusalTally.Bucket.MOD_DEFECT, RefusalTally.bucketOf(modDefect));
        assertEquals(0, RefusalTally.of(List.of(modDefect)).count(RefusalTally.Bucket.CAPABILITY_GAP));
    }

    /** 顺序确定性：同样的输入两种排列，计数完全相等（in() 保留输入顺序，因此只比计数与多重集）。 */
    @Test
    void countsDoNotDependOnInputOrder() {
        List<LoadRefusal> forward = List.of(gap(), unprovenLoaderDefect(), gap(), modDefect(), conflict());
        List<LoadRefusal> backward = List.of(conflict(), modDefect(), gap(), unprovenLoaderDefect(), gap());

        RefusalTally first = RefusalTally.of(forward);
        RefusalTally second = RefusalTally.of(backward);

        assertEquals(first.byBucket(), second.byBucket(), "桶计数不得依赖输入顺序");
        assertEquals(first.byCode(), second.byCode(), "码计数不得依赖输入顺序");
        assertEquals(first.total(), second.total());
        for (RefusalTally.Bucket bucket : RefusalTally.Bucket.values()) {
            assertEquals(
                    sortedDescriptions(first.in(bucket)),
                    sortedDescriptions(second.in(bucket)),
                    "桶内多重集不得依赖输入顺序: " + bucket.name());
        }
    }

    private static RefusalTally.Bucket bucketOfOccurrence(RefusalTally tally, LoadRefusal refusal) {
        for (RefusalTally.Bucket bucket : RefusalTally.Bucket.values()) {
            for (LoadRefusal inBucket : tally.in(bucket)) {
                if (inBucket == refusal) {
                    return bucket;
                }
            }
        }
        throw new AssertionError("记录不在任何桶里: " + refusal);
    }

    private static List<LoadRefusal> unionOfBuckets(RefusalTally tally) {
        List<LoadRefusal> union = new ArrayList<>();
        for (RefusalTally.Bucket bucket : RefusalTally.Bucket.values()) {
            union.addAll(tally.in(bucket));
        }
        return union;
    }

    private static List<String> sortedDescriptions(List<LoadRefusal> refusals) {
        List<String> descriptions = new ArrayList<>();
        for (LoadRefusal refusal : refusals) {
            descriptions.add(refusal.code() + "|" + refusal.subject() + "|" + refusal.detail());
        }
        descriptions.sort(String::compareTo);
        return descriptions;
    }

    private static LoadRefusal scopeGap() {
        return Refusals.capabilityGap(
                "mixin-preflight",
                INVARIANT,
                "CLS-005",
                CapabilityGapCodes.Code.MIXIN_TARGET_SCOPE_UNSUPPORTED.code(),
                "examplemod",
                "成员 <init>()V 在宿主类是构造函数，v1 注入目标只覆盖方法级目标，不做构造器语义推断");
    }

    private static LoadRefusal conflictAsCapabilityGap() {
        Attribution.ConflictWitness witness =
                new Attribution.ConflictWitness(List.of("modalpha", "modbeta"), Map.of("modalpha", true, "modbeta", true));
        // 用 MIXIN_TARGET_MEMBER_AMBIGUOUS：它仍在缺口集合里。此前这里用 SIGNATURE_MISMATCH，
        // 而那个码 2026-11-29 已按上游语义移出缺口集合（描述符换算成功之后才对不上 = 模组缺陷），
        // 这条用例要验的是「缺口码 + 冲突见证」，不该绑在一个已经换了归因的码上。
        LoadRefusal refusal = Refusals.refuse(new FailureClassifier.Draft(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_AMBIGUOUS.code(),
                "modalpha,modbeta",
                "CLS-005",
                "两条归属条件同时成立：缺口码配上完整冲突见证，用来验证优先级的唯一性",
                witness));
        assertInstanceOf(Attribution.ConflictWitness.class, refusal.attribution());
        return refusal;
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
