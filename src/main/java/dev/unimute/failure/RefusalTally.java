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
    private final int planSkipped;
    private final int injectionPointSkipped;

    private RefusalTally(
            Map<Bucket, List<LoadRefusal>> refusalsByBucket,
            Map<String, Integer> countByCode,
            int planSkipped,
            int injectionPointSkipped) {
        this.refusalsByBucket = refusalsByBucket;
        this.countByCode = countByCode;
        this.planSkipped = planSkipped;
        this.injectionPointSkipped = injectionPointSkipped;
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
    public static RefusalTally of(List<LoadRefusal> refusals, int planSkipped) {
        return of(refusals, planSkipped, 0);
    }

    /**
     * 两个<b>互不相干</b>的跳过计数：说清它们为什么要分开，比说清它们各是多少重要。
     *
     * <ul>
     *   <li>{@code planSkipped}：{@code required=false} 且<b>目标类不在</b>，静态计划把整条声明跳过了
     *       ——「可选目标不在」；</li>
     *   <li>{@code injectionPointSkipped}：目标类<b>在</b>，但注入点一处都没找到，注入台账里记 SKIPPED
     *       ——「目标在但注入点没找到」。</li>
     * </ul>
     *
     * <p>合成一个数会让玩家的「本次放弃了什么」少一整类：一个制品有 5 处 {@code @At} 零匹配、我们一处都
     * 没注入，判决行仍印 {@code skipped=0}。两者对玩家的话也不同——前者是「模组标了可选、目标缺失」，
     * 后者是「我们没找到该插的地方」，修的人方向不同。所以这里只有两个字段、两个访问器，**没有合计值**。
     *
     * <p>两个数都不进任何拒绝桶、不进 {@link #total()}、不出现在 {@link #byCode()}。
     *
     * @param planSkipped          静态计划跳过的声明数；不得为负
     * @param injectionPointSkipped 目标在而注入点未找到的数；不得为负，且<b>不许</b>在这里重算
     *                             （唯一来源是注入台账的 SKIPPED 行，重算即第二份判据）
     */
    public static RefusalTally of(List<LoadRefusal> refusals, int planSkipped, int injectionPointSkipped) {
        if (refusals == null) {
            throw new IllegalArgumentException("拒绝记录列表不得为空引用；无拒绝时传空列表");
        }
        if (planSkipped < 0) {
            throw new IllegalArgumentException("静态计划跳过的声明数不得为负: " + planSkipped);
        }
        if (injectionPointSkipped < 0) {
            throw new IllegalArgumentException("注入点级跳过数不得为负: " + injectionPointSkipped);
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
                Collections.unmodifiableMap(frozen),
                Collections.unmodifiableMap(codes),
                planSkipped,
                injectionPointSkipped);
    }

    /** 静态计划级跳过：{@code required=false} 且目标类不在。独立计数，不进任何拒绝桶。 */
    public int planSkipped() {
        return planSkipped;
    }

    /**
     * 临时别名，等于 {@link #planSkipped()}。
     *
     * <p><b>它的唯一用途是让还没拆开的打印面（{@code LoaderMain} 的 {@code skipped=}）继续编译</b>，
     * 而不是给「一个数两个名字」开先例：字段只有一个，别名只转发。打印面拆成两行之后（L5 那一笔）
     * 本方法必须删除——留着的话，下一个人会以为「跳过数」只有一个语义。
     *
     * @deprecated 用 {@link #planSkipped()} / {@link #injectionPointSkipped()} 分开取；
     *     打印面拆分完成后删除本方法。
     */
    @Deprecated(forRemoval = true)
    public int skipped() {
        return planSkipped;
    }

    /**
     * 注入点级跳过：目标类在、但注入点一处都没找到。独立计数，不进任何拒绝桶。
     *
     * <p>数与 {@link #planSkipped()} 分开印，不合成一个 {@code skipped=}。
     */
    public int injectionPointSkipped() {
        return injectionPointSkipped;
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
