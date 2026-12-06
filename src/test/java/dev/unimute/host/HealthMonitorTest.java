package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 健康判据：**「慢」与「死」必须分得开**。
 *
 * <h2>修的是什么</h2>
 *
 * <p>r28 真机里，车万女仆在解自己的默认资源包，二十秒没打日志就被判死并杀掉——它没死，它在干活。
 * 当时的判据只有一个输入：日志沉默。这里把它换成两个输入（加载分支的进度计数、本进程 CPU），
 * 并且**用两条只差一个变量的用例**把两面都钉住：
 *
 * <ol>
 *   <li>假加载器长时间不打印、但 {@code progress} 一直涨 → 永远是 {@code ALIVE}，不许被判 {@code BLOCKED}；</li>
 *   <li>假加载器真阻塞（progress 不动、CPU 低）→ 必须在预算之后判 {@code BLOCKED}，且判据行里带得出
 *       「progress=0 / cpu=…% / threshold=…%」这三格依据。</li>
 * </ol>
 *
 * <p>第三档 {@code BUSY}（没进度但 CPU 高）单独一条：它和 {@code ALIVE} 对看门狗是同一个处置（不杀），
 * 但混成一档之后，日志就再也说不清「模组在自己干活」与「我们在推进」。
 */
class HealthMonitorTest {

    private static final long MILLIS = 1_000_000L;

    @BeforeEach
    void reset() {
        HealthMonitor.resetForTests();
    }

    /** 变量一：一直在动，但从头到尾不打一行日志。 */
    @Test
    void aSilentButProgressingLoadIsNeverJudgedBlocked() {
        long now = 0L;
        LoadState.stage("mod:mod-ctor", "touhou_little_maid/unpack");
        for (int tick = 0; tick < 240; tick++) {
            // 每 500 ms 解一个文件：两分钟里一条日志都没有，但一直在动。
            LoadState.progress();
            now += 500L * MILLIS;
            HealthMonitor.Sample sample = HealthMonitor.sampleOnce(now, 1);

            assertEquals(HealthMonitor.Verdict.ALIVE, sample.verdict(), "进度在涨就必须判 ALIVE：" + sample.line());
            assertEquals(0L, sample.blockedForMillis(), "ALIVE 不许累计 blockedFor：" + sample.line());
            assertFalse(HealthMonitor.isBlocked(), "两分钟不动日志也不许判卡住：" + sample.line());
        }
    }

    /** 变量二：真的不动，CPU 也低。 */
    @Test
    void aRealBlockIsJudgedBlockedAndCarriesItsEvidence() {
        long now = 0L;
        LoadState.stage("mod:mod-ctor", "touhou_little_maid/unpack");
        HealthMonitor.sampleOnce(now, 1);
        assertFalse(HealthMonitor.isBlocked(), "第一次采样只是起点，不当场判死");

        for (int tick = 0; tick < 400; tick++) {
            now += 500L * MILLIS;
            HealthMonitor.sampleOnce(now, 1);
        }

        assertTrue(HealthMonitor.isBlocked(), "没有进度、CPU 1% 持续两百秒，必须判 BLOCKED");
        long blockedFor = HealthMonitor.blockedForMillis();
        assertTrue(blockedFor >= 180_000L, "blockedFor 要从第一次判 BLOCKED 起累计：" + blockedFor);
        String reason = HealthMonitor.blockedReason();
        assertTrue(reason.contains("progress=0"), "判据行必须写出「进度是 0」：" + reason);
        assertTrue(reason.contains("cpu=1%"), "判据行必须写出当时的 CPU：" + reason);
        assertTrue(reason.contains("threshold="), "判据行必须写出阈值，否则读者无法复核：" + reason);
    }

    /** 第三档：没有进度，但 CPU 在跑——那是模组在自己干活，不是死。 */
    @Test
    void highCpuWithoutProgressIsBusyNotBlocked() {
        long now = 0L;
        LoadState.stage("mod:mod-ctor", "touhou_little_maid/unpack");
        // 换段本身记了一次进度：把它算进基线，否则第一帧永远是 ALIVE，测不到 CPU 那一档。
        HealthMonitor.primeSeenProgressForTests();
        for (int tick = 0; tick < 240; tick++) {
            now += 500L * MILLIS;
            HealthMonitor.Sample sample = HealthMonitor.sampleOnce(now, 80);

            assertEquals(HealthMonitor.Verdict.BUSY, sample.verdict(), "CPU 高就是「在算」：" + sample.line());
            assertFalse(HealthMonitor.isBlocked(), "在算不许判卡住：" + sample.line());
        }
    }

    /** 平台不给 CPU 时按「在算」处理：宁可晚杀，也不许把「我们看不见」当成「它死了」。 */
    @Test
    void anUnknownCpuIsTreatedAsBusyRatherThanDead() {
        long now = 0L;
        LoadState.stage("mod:mod-ctor", "-");
        HealthMonitor.primeSeenProgressForTests();
        for (int tick = 0; tick < 240; tick++) {
            now += 500L * MILLIS;
            HealthMonitor.Sample sample = HealthMonitor.sampleOnce(now, -1);

            assertEquals(HealthMonitor.Verdict.BUSY, sample.verdict(), "拿不到 CPU 不许判死：" + sample.line());
            assertTrue(sample.line().contains("cpu=unknown"), "未知要写 unknown，不许写 0%：" + sample.line());
        }
    }
}
