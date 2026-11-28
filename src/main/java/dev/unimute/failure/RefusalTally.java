package dev.unimute.failure;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 拒绝记录的固定口径统计：缺口拒绝与真实缺陷分开计数。
 *
 * <p>分桶规则只有一条优先级：{@link CapabilityGapCodes#isCapabilityGap} 命中的拒绝记录一律进
 * {@link Bucket#CAPABILITY_GAP}，<b>即使</b>它的 {@link LoadRefusal#kind()} 是
 * {@link FailureKind#LOADER_DEFECT}（CLS-005 的插槽代数不完备在归因上仍属加载器缺陷，
 * 但它是"我们没实现"而不是"加载器有 bug"，两者混计会让拒绝率统计失去意义）。
 * 其余记录按 {@link LoadRefusal#kind()} 落桶。
 *
 * <p>不变量：{@link #total()} 恒等于各桶计数之和；{@link Bucket#CAPABILITY_GAP} 的计数绝不并入
 * {@link Bucket#LOADER_DEFECT}；桶与码的枚举顺序固定（{@link EnumMap} / {@link TreeMap}）；空输入全 0 且不抛。
 */
public final class RefusalTally {

    /** 统计桶。前三个对应失败三分法，能力缺口单列。 */
    public enum Bucket {
        CAPABILITY_GAP,
        LOADER_DEFECT,
        MOD_DEFECT,
        MOD_CONFLICT
    }

    private final Map<Bucket, List<LoadRefusal>> refusalsByBucket;
    private final Map<String, Integer> countByCode;

    private RefusalTally(Map<Bucket, List<LoadRefusal>> refusalsByBucket, Map<String, Integer> countByCode) {
        this.refusalsByBucket = refusalsByBucket;
        this.countByCode = countByCode;
    }

    public static RefusalTally of(List<LoadRefusal> refusals) {
        if (refusals == null) {
            throw new IllegalArgumentException("拒绝记录列表不得为空引用；无拒绝时传空列表");
        }
        Map<Bucket, List<LoadRefusal>> grouped = new EnumMap<>(Bucket.class);
        for (Bucket bucket : Bucket.values()) {
            grouped.put(bucket, new ArrayList<>());
        }
        Map<String, Integer> codes = new TreeMap<>();
        for (LoadRefusal refusal : refusals) {
            if (refusal == null) {
                throw new IllegalArgumentException("拒绝记录列表中不得包含空元素");
            }
            grouped.get(bucketOf(refusal)).add(refusal);
            codes.merge(refusal.code(), 1, Integer::sum);
        }
        Map<Bucket, List<LoadRefusal>> frozen = new EnumMap<>(Bucket.class);
        for (Bucket bucket : Bucket.values()) {
            frozen.put(bucket, List.copyOf(grouped.get(bucket)));
        }
        return new RefusalTally(Collections.unmodifiableMap(frozen), Collections.unmodifiableMap(codes));
    }

    private static Bucket bucketOf(LoadRefusal refusal) {
        if (CapabilityGapCodes.isCapabilityGap(refusal.code())) {
            return Bucket.CAPABILITY_GAP;
        }
        return switch (refusal.kind()) {
            case LOADER_DEFECT -> Bucket.LOADER_DEFECT;
            case MOD_DEFECT -> Bucket.MOD_DEFECT;
            case MOD_CONFLICT -> Bucket.MOD_CONFLICT;
        };
    }

    public int count(Bucket bucket) {
        return in(bucket).size();
    }

    public int total() {
        int sum = 0;
        for (Bucket bucket : Bucket.values()) {
            sum += count(bucket);
        }
        return sum;
    }

    /** 桶 → 计数；顺序固定为 {@link Bucket} 的声明顺序。 */
    public Map<Bucket, Integer> byBucket() {
        Map<Bucket, Integer> counts = new EnumMap<>(Bucket.class);
        for (Bucket bucket : Bucket.values()) {
            counts.put(bucket, count(bucket));
        }
        return Collections.unmodifiableMap(counts);
    }

    /** 失败码 → 计数；按码字符串升序。 */
    public Map<String, Integer> byCode() {
        return countByCode;
    }

    /** 该桶里的拒绝记录，保持输入顺序（调用方的拒绝记录本身已定序）。 */
    public List<LoadRefusal> in(Bucket bucket) {
        if (bucket == null) {
            throw new IllegalArgumentException("统计桶不得为空");
        }
        return refusalsByBucket.get(bucket);
    }
}
