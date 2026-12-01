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
 * <p>分桶规则只有一条优先级（实现只此一处：{@link #bucketOf(LoadRefusal)}）：
 * {@link CapabilityGapCodes#isCapabilityGap} 命中的拒绝记录一律进 {@link Bucket#CAPABILITY_GAP}，
 * <b>即使</b>它的 {@link LoadRefusal#kind()} 是 {@link FailureKind#LOADER_DEFECT}、
 * {@link FailureKind#MOD_DEFECT} 或 {@link FailureKind#MOD_CONFLICT}；其余记录按 {@link LoadRefusal#kind()} 落桶。
 *
 * <p>一条记录<b>只进一个桶</b>，不做"多桶同时计数"：缺口码与缺陷 kind 同时成立时只算缺口一次，
 * 因此 {@link #total()} 恒等于拒绝记录条数，同一个 {@link LoadRefusal} 在四个桶的 {@link #in(Bucket)}
 * 里最多出现一次。规则、否决理由与新增码的归类入口见 {@code docs/refusal-tally-rules.md}。
 *
 * <p>不变量：{@link #total()} 恒等于各桶计数之和，也恒等于输入条数；{@link #byCode()} 各计数之和等于
 * {@link #total()}；{@link Bucket#CAPABILITY_GAP} 的计数绝不并入 {@link Bucket#LOADER_DEFECT}；
 * 桶与码的枚举顺序固定（{@link EnumMap} / {@link TreeMap}），同样的输入与调用顺序无关地得到同样的计数；
 * 空输入全 0 且不抛。
 */
public final class RefusalTally {

    /**
     * 统计桶。前三个对应失败三分法，能力缺口与「我方实现错了」各单列。
     *
     * <p>{@link #LOADER_SELF_DEFECT} 与 {@link #CAPABILITY_GAP} 分开，是因为两者对玩家说的话完全不同：
     * 缺口是「这个功能我们还没做」，自缺陷是「这个功能我们做了，但做错了」——前者是待偿清单，
     * 后者是 bug。印成同一栏时，{@code TRACE_INVALID} / {@code ENTRYPOINT_NOT_REACHED} 会被读成
     * 「还没实现」，修的人方向就错了。
     */
    public enum Bucket {
        CAPABILITY_GAP,
        LOADER_SELF_DEFECT,
        LOADER_DEFECT,
        MOD_DEFECT,
        MOD_CONFLICT
    }

    private final Map<Bucket, List<LoadRefusal>> refusalsByBucket;
    private final Map<String, Integer> countByCode;
    private final int skippedOptional;

    private RefusalTally(
            Map<Bucket, List<LoadRefusal>> refusalsByBucket, Map<String, Integer> countByCode, int skippedOptional) {
        this.refusalsByBucket = refusalsByBucket;
        this.countByCode = countByCode;
        this.skippedOptional = skippedOptional;
    }

    public static RefusalTally of(List<LoadRefusal> refusals) {
        return of(refusals, 0);
    }

    /**
     * 同一份统计口径，外加一个<b>独立</b>的「按声明跳过的注入」计数。
     *
     * <p>被跳过的 required=false 注入不是拒绝记录：它不进任何桶、不计入 {@link #total()}、不出现在
     * {@link #byCode()}。单独成列是为了让 PASS 结果也能报告“跳过了多少”，同时不污染拒绝率的分母。
     *
     * @param skippedOptional required=false 且目标缺失、被静态计划跳过的注入数；不得为负
     */
    public static RefusalTally of(List<LoadRefusal> refusals, int skippedOptional) {
        if (refusals == null) {
            throw new IllegalArgumentException("拒绝记录列表不得为空引用；无拒绝时传空列表");
        }
        if (skippedOptional < 0) {
            throw new IllegalArgumentException("跳过的注入数不得为负: " + skippedOptional);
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
        return new RefusalTally(
                Collections.unmodifiableMap(frozen), Collections.unmodifiableMap(codes), skippedOptional);
    }

    /** 按 required=false 跳过的注入数：独立计数，不属于四个拒绝桶，也不计入 {@link #total()}。 */
    public int skipped() {
        return skippedOptional;
    }

    /**
     * 单条拒绝记录 → 唯一统计桶，这是全部统计口径的唯一定义处。
     *
     * <p>优先级固定：能力缺口码 → {@link Bucket#CAPABILITY_GAP}；否则按 {@link LoadRefusal#kind()}。
     * 两条同时成立时只算缺口一次，绝不重复计入 kind 对应的桶——缺口数渗进缺陷数会让缺陷计数失真，
     * 也会让总拒绝数大于拒绝记录条数（见 {@code docs/refusal-tally-rules.md}）。
     *
     * <p>新增码要落进缺口桶，唯一入口是 {@link CapabilityGapCodes} 的登记表；未登记的缺口码不会被认出，
     * 会按 kind 落进缺陷桶——所以登记与"存在"必须同处（{@code CapabilityGapCodesTest} 守护）。
     */
    public static Bucket bucketOf(LoadRefusal refusal) {
        if (refusal == null) {
            throw new IllegalArgumentException("拒绝记录不得为空引用");
        }
        // 分桶读归因表，不读 isCapabilityGap：后者回答「是不是缺口」（给审计与启动摘要用），
        // 前者回答「算谁的债」。两件事混用一个判断时，同一个码能在拒绝链上归我方、在报表里进另一栏。
        // 缺口与否只认 CapabilityGapCodes：那一张表回答的是「这件事我们是不是还没做」。
        // 归因表里的 OUR_DEBT 包含两类——没做（缺口）与做错（自缺陷），把它整体映进 CAPABILITY_GAP
        // 会让 TRACE_INVALID / ENTRYPOINT_NOT_REACHED 这类「我们做错了」印成「我们还没实现」。
        if (CapabilityGapCodes.isCapabilityGap(refusal.code())) {
            return Bucket.CAPABILITY_GAP;
        }
        java.util.Optional<AttributionTable.Debt> debt = AttributionTable.tryOf(refusal.code());
        if (debt.isPresent()) {
            return switch (debt.orElseThrow()) {
                case OUR_DEBT -> Bucket.LOADER_SELF_DEFECT;
                case MOD_DEFECT -> Bucket.MOD_DEFECT;
                case MOD_CONFLICT -> Bucket.MOD_CONFLICT;
            };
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
