package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 判决行与 tally 必须同源：同一条拒绝，两处说法不许不一致。
 *
 * <p>实测事故：appleskin 的拒绝行写 {@code LOADER_DEFECT/TRACE_INVALID}，而紧随其后的 tally 把同一件事
 * 算进 {@code CAPABILITY_GAP=1}。根因是那行 tally 写死在打印点，与判决各自推导——**同一事实两个说法**，
 * 报表会照着错的那栏聚合，等于替我们撒谎。
 *
 * <p>这里钉住的是 L1 这一侧的前提：{@link RefusalTally} 从一条拒绝推出的桶，必须与这条拒绝自己的
 * 类别一致；并把「trace 校验失败不是能力缺口」写死——它不是我们缺功能，是装配层出错。
 */
class RefusalTallyMatchesVerdictTest {

    /**
     * 与生产入口同形的一条「我们自己出错」的拒绝：加载器内部不变量被破坏。
     *
     * <p>举例从 {@code TRACE_INVALID} 换成 {@code ENTRYPOINT_NOT_REACHED}：前者已按裁定移进
     * {@code EventCodes}（装配期崩溃标记，不产出拒绝判决），拿它当拒绝记录本身就不再成立。
     * 这条用例要钉的东西没变——**桶读归因表、不读 kind**。
     */
    private static LoadRefusal ourDefectRefusal() {
        return Refusals.capabilityGap(
                "loader-main",
                "放行前必须给出自洽的 trace：trace 不自洽说明装配层已经出错",
                "CLS-025",
                Refusals.ENTRYPOINT_NOT_REACHED,
                "[appleskin]",
                "入口点声明了却没跑到：本次启动没有执行到它，原因由同一制品上更具体的那条明细给出");
    }

    /**
     * 桶读归因，kind 读缺口资格：这两件事内码分桶之后就分离了，此前用例把它们当成同一件事。
     *
     * <p>旧口径（「桶必须等于 kind」）成立于只有一种码的时代——那时「谁的过错」与「是不是我们缺功能」
     * 是同一个判断。归因表把两者拆开之后，同一个码完全可以「kind=LOADER_DEFECT、桶=缺口」：
     * trace 自检失败是我们的缺陷，而它同时是待偿的账。
     */
    @Test
    void tallyBucketReadsAttributionNotKind() {
        LoadRefusal refusal = ourDefectRefusal();
        RefusalTally tally = RefusalTally.of(List.of(refusal));

        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "装配层出错是加载器缺陷");
        assertEquals(
                AttributionTable.Debt.OUR_DEBT, AttributionTable.of(refusal.code()), "我们自己漏档是我方债");
        assertEquals(1, tally.total(), "一条拒绝只算一次");
        // 桶与 kind 无关（这一条没变），但「我方债」不再等于「缺口」：
        // 这一类是我们**写错了**（漏档），不是我们**没做到**——它进 LOADER_SELF_DEFECT。
        // 判据只有一处：CapabilityGapCodes.isCapabilityGap(code) 为假的 OUR_DEBT 就是自缺陷。
        assertFalse(
                CapabilityGapCodes.isCapabilityGap(refusal.code()),
                "这条码不是能力缺口：我们没有「还没实现」它，我们是把它漏掉了");
        assertEquals(
                1,
                tally.in(RefusalTally.Bucket.LOADER_SELF_DEFECT).size(),
                "归因是我方债且不是缺口 → 进自缺陷桶，与 kind 无关");
        assertEquals(
                0,
                tally.in(RefusalTally.Bucket.CAPABILITY_GAP).size(),
                "自缺陷不许记成「我们还没实现」：那一栏是待偿清单，不是垃圾桶");
        assertEquals(0, tally.in(RefusalTally.Bucket.LOADER_DEFECT).size(), "同一条不许在两个桶里各算一次");
    }

    /**
     * 新不变式：同一个码在 kind 与桶两处不许互相矛盾——桶必须与归因表一致。
     *
     * <p>这条替代了「桶 == kind」的位置。它挡的还是同一件事：两处各答一次，就必然有一天互相打脸，
     * 而报表会照着错的那栏聚合。
     */
    @Test
    void bucketNeverContradictsTheAttributionTable() {
        for (String code : AttributionTable.keys()) {
            AttributionTable.Debt debt = AttributionTable.of(code);
            // 桶只有两个来源，缺一不可：① 缺口码 → 缺口桶（这一档由 CapabilityGapCodes 决定，
            // 不由归因表决定）；② 其余按归因表的债。原先这里把 OUR_DEBT 整个等价成 CAPABILITY_GAP，
            // 于是「我们做错了」（ENTRYPOINT_NOT_REACHED 这类自缺陷）被印成「我们还没实现」。
            RefusalTally.Bucket expected = CapabilityGapCodes.isCapabilityGap(code)
                    ? RefusalTally.Bucket.CAPABILITY_GAP
                    : switch (debt) {
                        case OUR_DEBT -> RefusalTally.Bucket.LOADER_SELF_DEFECT;
                        case LOADER_DEFECT -> RefusalTally.Bucket.LOADER_DEFECT;
                        case MOD_DEFECT -> RefusalTally.Bucket.MOD_DEFECT;
                        case MOD_CONFLICT -> RefusalTally.Bucket.MOD_CONFLICT;
                    };
            if (debt == AttributionTable.Debt.MOD_CONFLICT) {
                // 冲突档不许从这个入口产出（它必须带可重算的最小见证），所以这里只断言它会拒绝。
                org.junit.jupiter.api.Assertions.assertThrows(
                        IllegalStateException.class,
                        () -> Refusals.capabilityGap(
                                "probe", "探针不变量", "CLS-005", code, "probe-subject", "探针用的拒绝理由，长度要过门禁下限"),
                        "冲突码 " + code + " 不许走缺陷入口");
                continue;
            }
            // 视野必须显式给成 COMPLETE：六参入口默认 unknown，那会把「模组有罪」的码降级成对侧码
            // （MIXIN_REQUIRED_TARGET_UNRESOLVED → …_NOT_PROVEN_ABSENT），于是断言比的是降级前的码、
            // 分桶读的是降级后的码，两处永远对不上。降级本身是对的，问题在这条用例拿它当探针。
            LoadRefusal refusal = Refusals.capabilityGap(
                    "probe",
                    "探针不变量",
                    "CLS-005",
                    code,
                    "probe-subject",
                    "探针用的拒绝理由，长度要过门禁下限",
                    new ViewEvidence(ViewEvidence.Completeness.COMPLETE, 0, "probe"));
            assertEquals(
                    expected,
                    RefusalTally.bucketOf(refusal),
                    "码 " + code + " 的归因是 " + debt + "，桶却是 " + RefusalTally.bucketOf(refusal));
        }
    }

    @Test
    void traceInvalidIsNotRegisteredAsACapabilityGapCode() {
        assertFalse(
                CapabilityGapCodes.isCapabilityGap("TRACE_INVALID"),
                "能力缺口是我们没实现的功能；trace 不自洽是装配层出错，两者混记会让缺口栏永远还不完");
    }

    @Test
    void singleRefusalProducesExactlyOneNonEmptyBucket() {
        RefusalTally tally = RefusalTally.of(List.of(ourDefectRefusal()));
        long nonEmpty = java.util.Arrays.stream(RefusalTally.Bucket.values())
                .filter(bucket -> !tally.in(bucket).isEmpty())
                .count();
        assertEquals(1, nonEmpty, "一条拒绝只进一个桶：否则 total 与各桶之和不再相等");
    }
}
