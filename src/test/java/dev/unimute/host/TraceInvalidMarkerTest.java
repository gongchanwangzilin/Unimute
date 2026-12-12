package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.contract.RefusalCodesExport;
import dev.unimute.failure.Attribution;
import dev.unimute.failure.AttributionTable;
import dev.unimute.failure.CodeLabels;
import dev.unimute.failure.CrashDiagnostic;
import dev.unimute.failure.EventCodes;
import dev.unimute.failure.FailureClassifier;
import dev.unimute.failure.LoadRefusal;
import dev.unimute.failure.RefusalTally;
import dev.unimute.failure.Refusals;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * {@code TRACE_INVALID} 是**装配期崩溃标记**，不是拒绝码——两个方向各钉一条，少一条这个判据就可能是常量。
 *
 * <p>正面：放行前的 trace 自检没过时，崩溃行必须同时带崩溃码与这个标记，读日志的人才知道「停在哪一步」。
 *
 * <p>反面（最要紧）：它**不进拒绝统计**——既不在按码聚合的拒绝表里，也不能被喂进 {@link RefusalTally}
 * 而不许一声不响地加一分。做反了，以后有人拿「按码聚合的拒绝数」当结论，就会把一次崩溃算成一次拒绝，
 * 那是「exit=1 与拒绝同形」的第二版。
 */
class TraceInvalidMarkerTest {

    private static final String SUBJECT = "trace-self-check";
    private static final String REASON = "放行前必须给出自洽的 trace：inputs 为空、阶段序列断了都算装配置错";

    @Test
    void crashLineCarriesBothTheCrashCodeAndTheEventMarker() {
        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> LoaderMain.requireSelfConsistentTrace(List.of("inputs 不能为空：放行的 trace 必须能说出加载了哪些制品")),
                "trace 不自洽必须抛（走 EXIT_ERROR），不是静默继续");

        assertTrue(thrown.getMessage().contains(CrashDiagnostic.CODE),
                "崩溃行必须带崩溃码，脚本按它把「我们崩了」与「模组被拒」分开: " + thrown.getMessage());
        assertTrue(thrown.getMessage().contains(EventCodes.TRACE_INVALID),
                "崩溃行必须带装配期标记，读日志的人才知道停在哪一步: " + thrown.getMessage());
        assertTrue(EventCodes.isEventCode(EventCodes.TRACE_INVALID),
                "这个标记的登记处必须是事件码表（不是拒绝码表）");
    }

    @Test
    void itCannotEnterRefusalStatisticsAtAll() {
        LoadRefusal asRefusal = Refusals.refuse(new FailureClassifier.Draft(
                EventCodes.TRACE_INVALID,
                SUBJECT,
                "CLS-004",
                REASON,
                new Attribution.LoaderInternal("loader-main", "放行前必须给出自洽的 trace", true)));

        IllegalStateException rejected = assertThrows(
                IllegalStateException.class,
                () -> RefusalTally.of(List.of(asRefusal)),
                "把它当拒绝记录喂进统计必须当场抛——静默计进某个桶就是一次账目造假");
        assertTrue(rejected.getMessage().contains(EventCodes.TRACE_INVALID),
                "抛出必须点名这个码: " + rejected.getMessage());

        LoadRefusal genuine = Refusals.capabilityGap(
                "loader-main",
                "入口点声明了要执行",
                "CLS-004",
                Refusals.ENTRYPOINT_NOT_REACHED,
                "examplemod",
                REASON);
        RefusalTally tally = RefusalTally.of(List.of(genuine));

        assertFalse(tally.byCode().containsKey(EventCodes.TRACE_INVALID),
                "按码聚合的拒绝表里不许有这一行: " + tally.byCode());
        assertEquals(1, tally.total(), "total 只数真实拒绝记录，不因一个装配期标记加一");
        int sumOfBuckets = Arrays.stream(RefusalTally.Bucket.values()).mapToInt(tally::count).sum();
        assertEquals(tally.total(), sumOfBuckets,
                "四桶之和必须仍等于 total：标记若被算进任一桶，这里就对不上");
    }

    @Test
    void itIsNotRegisteredAnywhereARefusalCodeWouldBe() {
        assertFalse(Refusals.declaredCodes().contains(EventCodes.TRACE_INVALID),
                "拒绝码表里不许再有它（登记处是 EventCodes）");
        assertTrue(CodeLabels.of(EventCodes.TRACE_INVALID).isEmpty(),
                "标签表只收拒绝码/缺口码；事件码的文案走崩溃行，不在这张表里");
        assertTrue(AttributionTable.tryOf(EventCodes.TRACE_INVALID).isEmpty(),
                "归因表只回答「这个拒绝算谁的债」；它不是拒绝，所以没有归因");
        assertFalse(RefusalCodesExport.json().contains(EventCodes.TRACE_INVALID),
                "机器可读的拒绝码表里不许有这一行——那一栏是给「按码聚合的拒绝数」用的");
    }
}
