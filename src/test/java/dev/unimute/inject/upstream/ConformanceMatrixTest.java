package dev.unimute.inject.upstream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.upstream.ConformancePolicy.Bucket;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 把矩阵钉在测试里。
 *
 * <p>四件事，一件都不许省：
 *
 * <ol>
 *   <li>每一族形态都在（漏一行没人会想起来）；</li>
 *   <li>每行都有上游出处与我们的判定位置（`文件:行` + commit sha），不允许「据说」；</li>
 *   <li>每行的「我们结局」来自一次真实运行，且**政策声明与实跑结局不矛盾**——把误杀记成对齐、
 *       或者把能力缺口记成漏洞，都会被这一条抓出来；</li>
 *   <li>当前「对齐」的那部分由 {@link #ALIGNED_BASELINE} 钉住，退回误杀/漏洞/能力缺口即红。</li>
 * </ol>
 *
 * <p>反过来，分栏本身不进失败条件：矩阵是账本，不是红绿灯。补上一族缺口时要做的事只有一件——
 * 把新对齐的 id 加进基线，并把那一行的分栏改掉。
 */
class ConformanceMatrixTest {

    /** 第一版必须全有的形态：族 → 必须出现的 id。 */
    private static final List<String> REQUIRED_IDS = List.of(
            "A01", "A02", "A03", "A04", "A05", "A06", "A07", "A08", "A09", "A10", "A11", "A12",
            "B01", "B02", "B03",
            "C01", "C02", "C03", "C04", "C05", "C06", "C07", "C08", "C09", "C10", "C11",
            "D01", "D02", "D03", "D04", "D05", "D06", "D07", "D08",
            "E01", "E02", "E03", "E04", "E05", "E06", "E07",
            "F01", "F02", "F03", "F04", "F05", "F06", "F07", "F08", "F09", "F10",
            "G01", "G02", "G03", "G04", "G05", "G06", "G07", "G08", "G09",
            "H01", "H02", "H03", "H04", "H05", "H06", "H07", "H08", "H09",
            "I01", "I02");

    /**
     * 当前与上游一致的行。回归基线，不是记分牌：加进来表示「以后不许退回」。
     */
    private static final Set<String> ALIGNED_BASELINE = Set.of(
            "A01", "A02", "A03", "A04", "A05", "A06", "A07",
            "B01", "B02", "B03",
            "C01", "C02", "C04", "C06", "C07", "C08",
            "D01", "D02", "D03", "D04", "D06", "D07", "D08",
            "E02", "E03", "E04", "E05", "E06", "E07",
            "F02", "F03", "F06", "F08", "F09",
            "G01", "G02", "G03", "G06", "G07", "G08", "G09",
            "H01", "H02", "H03", "H04", "H07", "H08",
            "I01", "I02");

    @Test
    void matrixCoversEveryRequiredShape() {
        Set<String> present = new LinkedHashSet<>();
        for (ConformanceCase testCase : ConformanceCases.all()) {
            present.add(testCase.id());
        }
        for (String id : REQUIRED_IDS) {
            assertTrue(present.contains(id), "矩阵缺了这一族形态：" + id);
        }
        assertEquals(REQUIRED_IDS.size(), present.size(), "矩阵里有重复 id 或未登记的 id：" + present);
    }

    @Test
    void everyRowHasUpstreamEvidenceAndOurJudgementSite() {
        for (ConformanceCase testCase : ConformanceCases.all()) {
            assertFalse(testCase.annotation().isBlank(), testCase.id() + " 没有注解原文");
            // 两个版本都在用：非次序类行取 master（0.8.7 世代）@4053421，次序类行取 1.20.1 生产用的
            // 0.8.5 @155314e6。判据是「必须带一个 commit sha」，不是「必须带某一个」。
            assertTrue(testCase.evidence().contains("@4053421") || testCase.evidence().contains("@155314e6"),
                    testCase.id() + " 的上游出处没带 commit sha：" + testCase.evidence());
            assertTrue(testCase.evidence().contains(":"),
                    testCase.id() + " 的上游出处没写行号：" + testCase.evidence());
            assertFalse(testCase.ourSite().isBlank(), testCase.id() + " 没有我们仓里的判定位置");
            assertTrue(testCase.ourSite().contains(":") || testCase.ourSite().contains("无对应实现"),
                    testCase.id() + " 的判定位置既不是 文件:行 也不是「无对应实现」：" + testCase.ourSite());
            assertFalse(ConformancePolicy.of(testCase.id()).alignedWhen().isBlank(),
                    testCase.id() + " 没写「修完拿什么算对齐」");
        }
    }

    @Test
    void everyRowHasARealOutcomeAndAPolicyThatMatchesIt() {
        List<ConformanceRunner.Row> rows = ConformanceRunner.run();
        assertEquals(REQUIRED_IDS.size(), rows.size());
        for (ConformanceRunner.Row row : rows) {
            assertFalse(row.observed().kind() == ConformanceRunner.Observed.Kind.NOT_RUN,
                    row.testCase().id() + " 没跑起来：" + row.observed().detail());
            assertFalse(row.contradiction(),
                    row.testCase().id() + " 的分栏与实跑结局矛盾：声明 " + row.bucket().label()
                            + "，实跑 " + row.observed().describe() + "，上游 "
                            + row.testCase().upstream().kind() + " " + row.testCase().upstream().count());
        }
        System.out.println(ConformanceRunner.render(rows));
    }

    @Test
    void alignedRowsStayAligned() {
        List<ConformanceRunner.Row> rows = ConformanceRunner.run();
        for (ConformanceRunner.Row row : rows) {
            if (!ALIGNED_BASELINE.contains(row.testCase().id())) {
                continue;
            }
            assertEquals(Bucket.ALIGNED, row.bucket(),
                    row.testCase().id() + " 已对齐的形态退回了：" + row.observed().describe());
        }
    }

    @Test
    void policyTableHasNoOrphanEntries() {
        Set<String> known = new LinkedHashSet<>();
        for (ConformanceCase testCase : ConformanceCases.all()) {
            known.add(testCase.id());
        }
        Map<Bucket, Integer> counts = ConformanceRunner.counts(ConformanceRunner.run());
        assertEquals(known.size(), ConformancePolicy.ids().size(),
                "政策表里有形态清单里不存在的 id：" + ConformancePolicy.ids());
        assertEquals(known.size(), counts.values().stream().mapToInt(Integer::intValue).sum());
    }
}
