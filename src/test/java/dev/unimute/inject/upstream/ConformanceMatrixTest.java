package dev.unimute.inject.upstream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.unimute.inject.upstream.ConformanceCase.Delta;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 把矩阵钉在测试里：<b>只钉「已对齐」的那部分</b>，delta 不进失败条件。
 *
 * <p>为什么这么切：这张表的价值是「我们和上游不一样」的那些行，把 delta 变成红会让表变成一片红、
 * 然后被注释掉。所以这里做三件事：
 *
 * <ol>
 *   <li>矩阵必须覆盖每一族形态（缺一行就失败）——漏掉的形态不会被任何人想起来；</li>
 *   <li>每一行的「我们结局」必须来自一次真实运行（{@code 未跑} 会让测试失败）——不允许用推断填空；</li>
 *   <li>当前已对齐的行由 {@link #ALIGNED_BASELINE} 钉住：任何一行从对齐退回缺/偏，测试立刻红。</li>
 * </ol>
 *
 * <p>补上一族缺口时要做的事只有一件：把新对齐的 id 加进 {@link #ALIGNED_BASELINE}，并在交接文档里改那一行。
 * 反过来<b>不许</b>为了变绿把 id 从基线里删掉——那等于把回归写成规格。
 */
class ConformanceMatrixTest {

    /** 第一版必须全有的形态：族 → 必须出现的 id。 */
    private static final List<String> REQUIRED_IDS = List.of(
            "A01", "A02", "A03", "A04", "A05", "A06", "A07", "A08", "A09", "A10", "A11", "A12",
            "B01", "B02", "B03",
            "C01", "C02", "C03", "C04", "C05", "C06", "C07",
            "D01", "D02", "D03", "D04", "D05",
            "E01", "E02", "E03", "E04",
            "F01", "F02", "F03", "F04", "F05", "F06",
            "G01", "G02", "G03", "G04", "G05", "G06", "G07", "G08", "G09",
            "H01", "H02", "H03", "H04", "H05", "H06",
            "I01", "I02");

    /**
     * 当前与上游一致的行。它是一份回归基线，不是「我们做对了多少」的记分牌：加进来表示「这一行以后不许退回」。
     *
     * <p>由 {@code ConformanceRunner} 的一次真实运行得出，逐条列在这里而不是按族整批列：整批列会把
     * 「同族里还有没对齐的」这件事藏起来。
     */
    private static final Set<String> ALIGNED_BASELINE = Set.of(
            "A01", "A02", "A03", "A04", "A05", "A06", "A07",
            "B01", "B03",
            "C02", "C06",
            "D01", "D02", "D03", "D04",
            "E01", "E02", "E03", "E04",
            "F01", "F02", "F03", "F04", "F06",
            "G01", "G02", "G03", "G06", "G07", "G08", "G09",
            "H01", "H02", "H04",
            "I02");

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
    void everyRowCarriesUpstreamEvidenceAndOurJudgementSite() {
        for (ConformanceCase testCase : ConformanceCases.all()) {
            assertNotNull(testCase.annotation());
            assertFalse(testCase.annotation().isBlank(), testCase.id() + " 没有注解原文");
            assertTrue(testCase.evidence().contains("@4053421"),
                    testCase.id() + " 的上游出处没带 commit sha：" + testCase.evidence());
            assertTrue(testCase.evidence().contains(":"),
                    testCase.id() + " 的上游出处没写行号：" + testCase.evidence());
            assertFalse(testCase.ourSite().isBlank(), testCase.id() + " 没有我们仓里的判定位置");
            assertTrue(testCase.ourSite().contains(":") || testCase.ourSite().contains("无对应实现"),
                    testCase.id() + " 的判定位置既不是 文件:行 也不是「无对应实现」：" + testCase.ourSite());
        }
    }

    @Test
    void everyRowHasARealOutcome() {
        List<ConformanceRunner.Row> rows = ConformanceRunner.run();
        assertEquals(REQUIRED_IDS.size(), rows.size());
        for (ConformanceRunner.Row row : rows) {
            assertFalse(row.observed().kind() == ConformanceRunner.Observed.Kind.NOT_RUN,
                    row.testCase().id() + " 没跑起来：" + row.observed().detail());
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
            assertEquals(Delta.ALIGNED, row.delta(),
                    row.testCase().id() + " 已对齐的形态退回了：" + row.observed().describe()
                            + "；上游期望 "
                            + row.testCase().upstream().kind() + " " + row.testCase().upstream().note());
        }
    }
}
