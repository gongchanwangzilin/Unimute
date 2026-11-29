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

    /** 与生产入口同形的 trace 校验拒绝：加载器内部不变量被破坏。 */
    private static LoadRefusal traceInvalid() {
        return Refusals.capabilityGap(
                "loader-main",
                "放行前必须给出自洽的 trace：trace 不自洽说明装配层已经出错",
                "CLS-025",
                "TRACE_INVALID",
                "[appleskin]",
                "trace 校验未通过，拒绝放行: inputs 不能为空：放行的 trace 必须能说出加载了哪些制品");
    }

    @Test
    void tallyBucketAgreesWithTheRefusalsOwnKind() {
        LoadRefusal refusal = traceInvalid();
        RefusalTally tally = RefusalTally.of(List.of(refusal));

        assertEquals(FailureKind.LOADER_DEFECT, refusal.kind(), "装配层出错是加载器缺陷");
        assertEquals(1, tally.total(), "一条拒绝只算一次");
        assertEquals(
                1,
                tally.in(RefusalTally.Bucket.LOADER_DEFECT).size(),
                "判决行说是 LOADER_DEFECT，tally 就必须把它算进这一栏");
        assertEquals(0, tally.in(RefusalTally.Bucket.CAPABILITY_GAP).size(), "trace 校验失败不是能力缺口");
    }

    @Test
    void traceInvalidIsNotRegisteredAsACapabilityGapCode() {
        assertFalse(
                CapabilityGapCodes.isCapabilityGap("TRACE_INVALID"),
                "能力缺口是我们没实现的功能；trace 不自洽是装配层出错，两者混记会让缺口栏永远还不完");
    }

    @Test
    void singleRefusalProducesExactlyOneNonEmptyBucket() {
        RefusalTally tally = RefusalTally.of(List.of(traceInvalid()));
        long nonEmpty = java.util.Arrays.stream(RefusalTally.Bucket.values())
                .filter(bucket -> !tally.in(bucket).isEmpty())
                .count();
        assertEquals(1, nonEmpty, "一条拒绝只进一个桶：否则 total 与各桶之和不再相等");
    }
}
